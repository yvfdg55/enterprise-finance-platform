from __future__ import annotations

import asyncio
from collections import defaultdict
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta, timezone
from decimal import Decimal, InvalidOperation
from statistics import mean, pstdev
from typing import Any, Iterable, Sequence
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from app.models import Department, Employee, FinancialTransaction

REVENUE_TYPES = frozenset({'revenue', 'sale', 'income', 'cash_in'})
EXPENSE_TYPES = frozenset({'expense', 'cost', 'operating_expense', 'cash_out'})
POSTED_STATUSES = frozenset({'posted', 'settled', 'completed'})


class FinancialAnalyticsError(ValueError):
    pass


@dataclass(frozen=True)
class FinancialPeriod:
    start: date
    end: date

    def __post_init__(self) -> None:
        if self.end < self.start:
            raise FinancialAnalyticsError('end_date must be on or after start_date')

    @property
    def end_exclusive(self) -> datetime:
        return datetime.combine(self.end + timedelta(days=1), time.min, tzinfo=timezone.utc)

    @property
    def start_inclusive(self) -> datetime:
        return datetime.combine(self.start, time.min, tzinfo=timezone.utc)


@dataclass(frozen=True)
class CalculationProvenance:
    function: str
    tenant_id: str
    period_start: str
    period_end: str
    currency: str
    source_table: str
    formula: str
    record_count: int
    generated_at: str

    def as_dict(self) -> dict[str, Any]:
        return self.__dict__.copy()


@dataclass(frozen=True)
class MetricResult:
    metric: str
    value: Decimal
    currency: str
    unit: str
    provenance: CalculationProvenance
    missing_data: bool = False

    def as_dict(self) -> dict[str, Any]:
        return {
            'metric': self.metric, 'value': str(self.value), 'currency': self.currency,
            'unit': self.unit, 'missing_data': self.missing_data,
            'provenance': self.provenance.as_dict(),
        }


@dataclass(frozen=True)
class TransactionRow:
    id: str
    amount: Decimal
    transaction_type: str
    occurred_at: datetime
    employee_id: str | None
    description: str | None


class FinancialAnalyticsEngine:
    """Read-only, deterministic financial calculations over posted transactions."""

    def __init__(self, session_factory: async_sessionmaker[AsyncSession]):
        self.session_factory = session_factory

    @staticmethod
    def validate_period(start_date: date, end_date: date) -> FinancialPeriod:
        return FinancialPeriod(start_date, end_date)

    @staticmethod
    def _provenance(function: str, tenant_id: UUID | str, period: FinancialPeriod, currency: str,
                    formula: str, record_count: int) -> CalculationProvenance:
        return CalculationProvenance(
            function=function, tenant_id=str(tenant_id), period_start=period.start.isoformat(),
            period_end=period.end.isoformat(), currency=currency.upper(),
            source_table='financial_transactions', formula=formula, record_count=record_count,
            generated_at=datetime.now(timezone.utc).isoformat(),
        )

    async def _rows(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> list[TransactionRow]:
        normalized_currency = currency.upper()
        async with self.session_factory() as session:
            statement = select(FinancialTransaction).where(
                FinancialTransaction.tenant_id == tenant_id,
                FinancialTransaction.occurred_at >= period.start_inclusive,
                FinancialTransaction.occurred_at < period.end_exclusive,
                FinancialTransaction.currency == normalized_currency,
                FinancialTransaction.status.in_(POSTED_STATUSES),
            )
            result = await session.scalars(statement)
            return [TransactionRow(
                id=str(row.id), amount=Decimal(row.amount), transaction_type=row.transaction_type.lower(),
                occurred_at=row.occurred_at, employee_id=str(row.employee_id) if row.employee_id else None,
                description=row.description,
            ) for row in result.all()]

    @staticmethod
    def _metric(function: str, tenant_id: UUID | str, period: FinancialPeriod, currency: str,
                formula: str, rows: Sequence[TransactionRow], value: Decimal, metric: str,
                missing_data: bool = False) -> MetricResult:
        return MetricResult(metric, value, currency.upper(), 'major_currency_unit',
                            FinancialAnalyticsEngine._provenance(function, tenant_id, period, currency, formula, len(rows)),
                            missing_data=missing_data)

    async def get_revenue(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> MetricResult:
        rows = await self._rows(tenant_id, period, currency)
        value = sum((row.amount for row in rows if row.transaction_type in REVENUE_TYPES and row.amount > 0), Decimal('0'))
        return self._metric('get_revenue', tenant_id, period, currency, 'SUM(amount) WHERE transaction_type IN revenue_types AND amount > 0', rows, value, 'revenue', not rows)

    async def get_expenses(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> MetricResult:
        rows = await self._rows(tenant_id, period, currency)
        value = sum((abs(row.amount) for row in rows if row.transaction_type in EXPENSE_TYPES), Decimal('0'))
        return self._metric('get_expenses', tenant_id, period, currency, 'SUM(ABS(amount)) WHERE transaction_type IN expense_types', rows, value, 'expenses', not rows)

    async def get_net_profit(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> MetricResult:
        rows = await self._rows(tenant_id, period, currency)
        revenue = sum((row.amount for row in rows if row.transaction_type in REVENUE_TYPES and row.amount > 0), Decimal('0'))
        expenses = sum((abs(row.amount) for row in rows if row.transaction_type in EXPENSE_TYPES), Decimal('0'))
        return self._metric('get_net_profit', tenant_id, period, currency, 'SUM(revenue amounts) - SUM(ABS(expense amounts))', rows, revenue - expenses, 'net_profit', not rows)

    async def calculate_profit_margin(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> MetricResult:
        rows = await self._rows(tenant_id, period, currency)
        revenue = sum((row.amount for row in rows if row.transaction_type in REVENUE_TYPES and row.amount > 0), Decimal('0'))
        expenses = sum((abs(row.amount) for row in rows if row.transaction_type in EXPENSE_TYPES), Decimal('0'))
        value = ((revenue - expenses) / revenue * Decimal('100')) if revenue else Decimal('0')
        return self._metric('calculate_profit_margin', tenant_id, period, currency, '(revenue - expenses) / revenue * 100; zero when revenue is zero', rows, value, 'profit_margin_percent', not rows)

    async def get_cash_flow(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> MetricResult:
        rows = await self._rows(tenant_id, period, currency)
        value = sum((row.amount for row in rows), Decimal('0'))
        return self._metric('get_cash_flow', tenant_id, period, currency, 'SUM(amount) over all posted transactions', rows, value, 'cash_flow', not rows)

    async def aggregate_transactions(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> list[dict[str, Any]]:
        rows = await self._rows(tenant_id, period, currency)
        grouped: defaultdict[str, dict[str, Decimal | int]] = defaultdict(lambda: {'count': 0, 'amount': Decimal('0')})
        for row in rows:
            grouped[row.transaction_type]['count'] += 1
            grouped[row.transaction_type]['amount'] += row.amount
        provenance = self._provenance('aggregate_transactions', tenant_id, period, currency, 'GROUP BY transaction_type; SUM(amount)', len(rows)).as_dict()
        return [
            {'transaction_type': key, 'count': int(value['count']), 'amount': str(value['amount']),
             'currency': currency.upper(), 'provenance': provenance}
            for key, value in sorted(grouped.items())
        ]

    async def compare_departments(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str) -> list[dict[str, Any]]:
        rows = await self._rows(tenant_id, period, currency)
        employee_ids = {row.employee_id for row in rows if row.employee_id}
        mapping: dict[str, str] = {}
        async with self.session_factory() as session:
            if employee_ids:
                result = await session.execute(select(Employee.id, Employee.department_id, Department.name).join(Department, Department.id == Employee.department_id, isouter=True).where(
                    Employee.id.in_([UUID(value) for value in employee_ids]), Employee.tenant_id == tenant_id,
                    (Department.tenant_id == tenant_id) | (Department.id.is_(None)),
                ))
                mapping = {str(employee_id): str(department_name or 'Unassigned') for employee_id, _department_id, department_name in result.all()}
        grouped: defaultdict[str, dict[str, Decimal]] = defaultdict(lambda: {'revenue': Decimal('0'), 'expenses': Decimal('0'), 'net_profit': Decimal('0')})
        for row in rows:
            name = mapping.get(row.employee_id or '', 'Unassigned')
            if row.transaction_type in REVENUE_TYPES and row.amount > 0:
                grouped[name]['revenue'] += row.amount
            elif row.transaction_type in EXPENSE_TYPES:
                grouped[name]['expenses'] += abs(row.amount)
        output = []
        provenance = self._provenance('compare_departments', tenant_id, period, currency, 'group by employee.department_id; net_profit = revenue - expenses', len(rows)).as_dict()
        for department_name, values in sorted(grouped.items()):
            values['net_profit'] = values['revenue'] - values['expenses']
            output.append({'department': department_name, **{key: str(value) for key, value in values.items()}, 'currency': currency.upper(), 'provenance': provenance})
        return output

    async def compare_periods(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str, grain: str = 'monthly') -> list[dict[str, Any]]:
        if grain not in {'monthly', 'quarterly'}:
            raise FinancialAnalyticsError('grain must be monthly or quarterly')
        rows = await self._rows(tenant_id, period, currency)
        grouped: defaultdict[str, list[TransactionRow]] = defaultdict(list)
        for row in rows:
            if grain == 'monthly':
                key = row.occurred_at.date().replace(day=1).isoformat()
            else:
                quarter = ((row.occurred_at.month - 1) // 3) + 1
                key = f'{row.occurred_at.year}-Q{quarter}'
            grouped[key].append(row)
        output = []
        for key, group in sorted(grouped.items()):
            revenue = sum((r.amount for r in group if r.transaction_type in REVENUE_TYPES and r.amount > 0), Decimal('0'))
            expenses = sum((abs(r.amount) for r in group if r.transaction_type in EXPENSE_TYPES), Decimal('0'))
            output.append({'period': key, 'revenue': str(revenue), 'expenses': str(expenses), 'net_profit': str(revenue - expenses), 'currency': currency.upper(), 'record_count': len(group)})
        return output

    async def detect_unusual_transactions(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str, z_threshold: Decimal = Decimal('3')) -> list[dict[str, Any]]:
        rows = await self._rows(tenant_id, period, currency)
        amounts = [abs(row.amount) for row in rows]
        if len(amounts) < 3:
            return []
        average = Decimal(str(mean(float(value) for value in amounts)))
        deviation = Decimal(str(pstdev(float(value) for value in amounts)))
        if deviation == 0:
            return []
        output = []
        for row in rows:
            z_score = (abs(row.amount) - average) / deviation
            if z_score > z_threshold:
                output.append({'transaction_id': row.id, 'amount': str(row.amount), 'currency': currency.upper(), 'transaction_type': row.transaction_type, 'occurred_at': row.occurred_at.isoformat(), 'z_score': str(z_score), 'description': row.description})
        return output

    async def report(self, tenant_id: UUID | str, period: FinancialPeriod, currency: str, grain: str = 'monthly') -> dict[str, Any]:
        revenue, expenses, profit, margin, cash_flow = await asyncio.gather(
            self.get_revenue(tenant_id, period, currency), self.get_expenses(tenant_id, period, currency),
            self.get_net_profit(tenant_id, period, currency), self.calculate_profit_margin(tenant_id, period, currency),
            self.get_cash_flow(tenant_id, period, currency),
        )
        return {
            'period': {'start_date': period.start.isoformat(), 'end_date': period.end.isoformat()},
            'currency': currency.upper(), 'revenue': revenue.as_dict(), 'expenses': expenses.as_dict(),
            'net_profit': profit.as_dict(), 'profit_margin': margin.as_dict(), 'cash_flow': cash_flow.as_dict(),
            'transaction_aggregation': await self.aggregate_transactions(tenant_id, period, currency),
            'department_comparison': await self.compare_departments(tenant_id, period, currency),
            'period_comparison': await self.compare_periods(tenant_id, period, currency, grain),
            'unusual_transactions': await self.detect_unusual_transactions(tenant_id, period, currency),
            'calculation_policy': {'posted_statuses': sorted(POSTED_STATUSES), 'revenue_types': sorted(REVENUE_TYPES), 'expense_types': sorted(EXPENSE_TYPES)},
        }

    @staticmethod
    def to_rag_context(report: dict[str, Any]) -> str:
        """Create trusted, deterministic analytical context; an LLM may explain it but cannot recalculate it."""
        return (
            f"Financial analysis for {report['period']['start_date']} to {report['period']['end_date']} "
            f"in {report['currency']}: revenue={report['revenue']['value']}, "
            f"expenses={report['expenses']['value']}, net_profit={report['net_profit']['value']}, "
            f"profit_margin_percent={report['profit_margin']['value']}, cash_flow={report['cash_flow']['value']}. "
            f"Calculation provenance is included in each metric."
        )
