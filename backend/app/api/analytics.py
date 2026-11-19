from __future__ import annotations

from datetime import date
from uuid import UUID

from fastapi import APIRouter, Header, HTTPException, Query
from pydantic import BaseModel, Field, model_validator

from app.analytics.financial import FinancialAnalyticsEngine, FinancialAnalyticsError, FinancialPeriod
from app.database.session import AsyncSessionLocal

router = APIRouter(prefix='/api/v1/analytics/financial', tags=['financial-analytics'])
engine = FinancialAnalyticsEngine(AsyncSessionLocal)


class FinancialAnalyticsRequest(BaseModel):
    start_date: date
    end_date: date
    currency: str = Field(default='USD', min_length=3, max_length=3, pattern='^[A-Za-z]{3}$')
    grain: str = Field(default='monthly', pattern='^(monthly|quarterly)$')

    @model_validator(mode='after')
    def validate_dates(self):
        if self.end_date < self.start_date:
            raise ValueError('end_date must be on or after start_date')
        return self


def _period(start_date: date, end_date: date) -> FinancialPeriod:
    try:
        return engine.validate_period(start_date, end_date)
    except FinancialAnalyticsError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


async def _report(request: FinancialAnalyticsRequest, tenant_id: UUID) -> dict:
    report = await engine.report(tenant_id, _period(request.start_date, request.end_date), request.currency.upper(), request.grain)
    report['rag_context'] = engine.to_rag_context(report)
    return report


@router.post('')
async def financial_analysis(request: FinancialAnalyticsRequest, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    return await _report(request, x_tenant_id)


@router.get('/reports')
async def financial_reports(
    start_date: date = Query(...), end_date: date = Query(...),
    currency: str = Query(default='USD', min_length=3, max_length=3, pattern='^[A-Za-z]{3}$'),
    grain: str = Query(default='monthly', pattern='^(monthly|quarterly)$'),
    x_tenant_id: UUID = Header(..., alias='X-Tenant-Id'),
):
    request = FinancialAnalyticsRequest(start_date=start_date, end_date=end_date, currency=currency, grain=grain)
    return await _report(request, x_tenant_id)
