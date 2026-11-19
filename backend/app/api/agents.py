from __future__ import annotations

from datetime import date
from uuid import UUID

from fastapi import APIRouter, Header
from pydantic import BaseModel, Field, model_validator

from app.agents.models import AgentRequest, ValidatedReport
from app.agents.tools import ToolRegistry
from app.agents.workflow import MultiAgentWorkflow
from app.analytics.financial import FinancialAnalyticsEngine
from app.database.session import AsyncSessionLocal

router = APIRouter(prefix='/api/v1/agents', tags=['multi-agent'])
workflow = MultiAgentWorkflow(ToolRegistry(FinancialAnalyticsEngine(AsyncSessionLocal)))


class AgentAnalyzeRequest(BaseModel):
    query: str = Field(min_length=1, max_length=4000)
    start_date: date | None = None
    end_date: date | None = None
    currency: str = Field(default='USD', min_length=3, max_length=3, pattern='^[A-Za-z]{3}$')
    thread_id: str | None = Field(default=None, max_length=200)

    @model_validator(mode='after')
    def dates_are_complete(self):
        if (self.start_date is None) != (self.end_date is None):
            raise ValueError('start_date and end_date must be supplied together')
        if self.start_date and self.end_date and self.end_date < self.start_date:
            raise ValueError('end_date must be on or after start_date')
        return self


@router.post('/analyze')
async def analyze(request: AgentAnalyzeRequest, x_tenant_id: UUID = Header(..., alias='X-Tenant-Id')):
    # In production this permission set must come from verified JWT/RBAC context,
    # never from agent-generated text or an untrusted request body.
    agent_request = AgentRequest(
        query=request.query, tenant_id=x_tenant_id,
        start_date=request.start_date.isoformat() if request.start_date else None,
        end_date=request.end_date.isoformat() if request.end_date else None,
        currency=request.currency.upper(), permissions=frozenset({'analytics:read'}),
    )
    report: ValidatedReport = await workflow.run(agent_request, request.thread_id)
    return report.model_dump()
