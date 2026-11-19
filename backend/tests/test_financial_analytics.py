from datetime import date, datetime, timezone
from decimal import Decimal

import pytest

from app.analytics.financial import FinancialAnalyticsEngine, FinancialAnalyticsError, FinancialPeriod, TransactionRow
from app.api.analytics import FinancialAnalyticsRequest


class FixtureEngine(FinancialAnalyticsEngine):
    def __init__(self, rows):
        super().__init__(None)
        self.fixture_rows = rows

    async def _rows(self, tenant_id, period, currency):
        return self.fixture_rows


@pytest.fixture
def engine():
    rows = [
        TransactionRow('r1', Decimal('1000.00'), 'revenue', datetime(2026, 1, 10, tzinfo=timezone.utc), None, 'sales'),
        TransactionRow('r2', Decimal('500.00'), 'sale', datetime(2026, 2, 10, tzinfo=timezone.utc), None, 'sales'),
        TransactionRow('e1', Decimal('-300.00'), 'expense', datetime(2026, 1, 12, tzinfo=timezone.utc), None, 'rent'),
        TransactionRow('e2', Decimal('-100.00'), 'operating_expense', datetime(2026, 2, 12, tzinfo=timezone.utc), None, 'software'),
        TransactionRow('x1', Decimal('-50.00'), 'transfer', datetime(2026, 2, 15, tzinfo=timezone.utc), None, 'internal transfer'),
    ]
    return FixtureEngine(rows)


@pytest.mark.asyncio
async def test_known_financial_answers(engine):
    period = FinancialPeriod(date(2026, 1, 1), date(2026, 2, 28))
    revenue = await engine.get_revenue('tenant', period, 'usd')
    expenses = await engine.get_expenses('tenant', period, 'USD')
    profit = await engine.get_net_profit('tenant', period, 'USD')
    margin = await engine.calculate_profit_margin('tenant', period, 'USD')
    cash_flow = await engine.get_cash_flow('tenant', period, 'USD')
    assert revenue.value == Decimal('1500.00')
    assert expenses.value == Decimal('400.00')
    assert profit.value == Decimal('1100.00')
    assert margin.value == Decimal('1100') / Decimal('1500') * Decimal('100')
    assert cash_flow.value == Decimal('1050.00')
    assert revenue.provenance.formula.startswith('SUM(amount)')
    assert revenue.provenance.currency == 'USD'


@pytest.mark.asyncio
async def test_monthly_and_quarterly_comparisons_are_deterministic(engine):
    period = FinancialPeriod(date(2026, 1, 1), date(2026, 3, 31))
    monthly = await engine.compare_periods('tenant', period, 'USD', 'monthly')
    quarterly = await engine.compare_periods('tenant', period, 'USD', 'quarterly')
    assert monthly[0]['period'] == '2026-01-01'
    assert monthly[0]['net_profit'] == '700.00'
    assert monthly[1]['net_profit'] == '400.00'
    assert quarterly[0]['period'] == '2026-Q1'
    assert quarterly[0]['net_profit'] == '1100.00'


@pytest.mark.asyncio
async def test_transaction_aggregation_preserves_unknown_types(engine):
    result = await engine.aggregate_transactions('tenant', FinancialPeriod(date(2026, 1, 1), date(2026, 2, 28)), 'USD')
    by_type = {item['transaction_type']: item for item in result}
    assert by_type['revenue']['count'] == 1
    assert by_type['transfer']['amount'] == '-50.00'
    assert by_type['transfer']['provenance']['formula'].startswith('GROUP BY')


def test_period_and_request_validation():
    with pytest.raises(FinancialAnalyticsError):
        FinancialPeriod(date(2026, 2, 1), date(2026, 1, 31))
    with pytest.raises(ValueError):
        FinancialAnalyticsRequest(start_date=date(2026, 2, 1), end_date=date(2026, 1, 31))


@pytest.mark.asyncio
async def test_missing_data_is_explicit(engine):
    empty_engine = FixtureEngine([])
    result = await empty_engine.get_revenue('tenant', FinancialPeriod(date(2027, 1, 1), date(2027, 1, 31)), 'USD')
    assert result.value == Decimal('0')
    assert result.missing_data is True


@pytest.mark.asyncio
async def test_anomaly_detection_is_not_delegated_to_llm():
    rows = [
        TransactionRow(str(index), Decimal(str(value)), 'expense', datetime(2026, 1, index, tzinfo=timezone.utc), None, None)
        for index, value in enumerate([10, 11, 9, 10, 1000], 1)
    ]
    engine = FixtureEngine(rows)
    anomalies = await engine.detect_unusual_transactions('tenant', FinancialPeriod(date(2026, 1, 1), date(2026, 1, 31)), 'USD', Decimal('1.5'))
    assert [item['transaction_id'] for item in anomalies] == ['5']
