from types import SimpleNamespace
from uuid import uuid4

import pytest

from app.agents.models import AgentPolicy, AgentRequest
from app.agents.tools import HumanApprovalRequired, ToolPermissionError, ToolRegistry
from app.agents.workflow import MultiAgentWorkflow


def test_manager_routing_is_deterministic():
    assert MultiAgentWorkflow._classify('What is revenue and net profit?') == ['financial']
    assert MultiAgentWorkflow._classify('Compare employee salary and legal contract') == ['legal', 'hr']
    assert MultiAgentWorkflow._classify('unknown request') == ['research']


@pytest.mark.asyncio
async def test_tool_permissions_and_human_approval_are_enforced():
    registry = ToolRegistry()
    request = AgentRequest(query='x', tenant_id=uuid4(), permissions=frozenset({'analytics:read'}))
    with pytest.raises(ToolPermissionError):
        await registry.invoke('legal', 'financial.analytics', request)
    without_permission = AgentRequest(query='x', tenant_id=uuid4(), permissions=frozenset())
    with pytest.raises(ToolPermissionError):
        await registry.invoke('financial', 'financial.analytics', without_permission)
    approved = AgentRequest(query='x', tenant_id=uuid4(), permissions=frozenset({'action:execute'}))
    with pytest.raises(HumanApprovalRequired):
        await registry.invoke('manager', 'consequential.action', approved)


@pytest.mark.asyncio
async def test_financial_workflow_returns_validated_structured_output():
    class FakeFinancialEngine:
        async def report(self, tenant_id, period, currency):
            provenance = {'function': 'get_revenue', 'tenant_id': str(tenant_id), 'formula': 'SUM(amount)'}
            metric = {'value': '100.00', 'currency': currency, 'provenance': provenance}
            return {
                'period': {'start_date': period.start.isoformat(), 'end_date': period.end.isoformat()},
                'currency': currency, 'revenue': metric, 'expenses': metric,
                'net_profit': metric, 'profit_margin': metric, 'cash_flow': metric,
            }
    workflow = MultiAgentWorkflow(ToolRegistry(FakeFinancialEngine()), AgentPolicy(timeout_seconds=2, retries=0))
    request = AgentRequest(query='What is revenue?', tenant_id=uuid4(), start_date='2026-01-01', end_date='2026-01-31', permissions=frozenset({'analytics:read'}))
    report = await workflow.run(request, thread_id='test-financial-workflow')
    assert report.status == 'validated'
    assert report.rejected_outputs == []
    assert report.evidence[0].tenant_id == str(request.tenant_id)
    assert any(item['stage'] == 'manager' for item in report.execution_log)
    assert any(item['stage'] == 'evidence_validator' for item in report.execution_log)


@pytest.mark.asyncio
async def test_validator_rejects_wrong_tenant_output():
    from app.agents.models import AgentOutput, EvidenceItem
    registry = ToolRegistry()
    tenant = uuid4()
    async def bad_handler(request):
        return AgentOutput(agent='research', status='completed', findings=[{'answer': 'bad'}], evidence=[EvidenceItem(
            evidence_id='bad', source='test', tenant_id=str(uuid4()), provenance={'source': 'test'}
        )])
    registry = ToolRegistry(handlers={'evidence.search': bad_handler})
    workflow = MultiAgentWorkflow(registry, AgentPolicy(timeout_seconds=2, retries=0))
    request = AgentRequest(query='research this', tenant_id=tenant, permissions=frozenset({'evidence:read'}))
    report = await workflow.run(request, thread_id='test-wrong-tenant')
    assert report.status == 'rejected'
    assert report.rejected_outputs == ['research']
