from __future__ import annotations

import asyncio
from datetime import date
from typing import Any, Awaitable, Callable

from app.analytics.financial import FinancialAnalyticsEngine, FinancialPeriod

from .models import AgentRequest, AgentOutput, AgentPolicy, AgentName, EvidenceItem, ToolSpec

ToolHandler = Callable[[AgentRequest], Awaitable[AgentOutput]]


class ToolPermissionError(PermissionError):
    pass


class HumanApprovalRequired(PermissionError):
    pass


class ToolRegistry:
    """The only gateway agents can use; agents never receive a DB session."""

    def __init__(self, financial_engine: FinancialAnalyticsEngine | None = None, handlers: dict[str, ToolHandler] | None = None):
        self.financial_engine = financial_engine
        self.handlers = handlers or {}
        self.specs = {
            'financial.analytics': ToolSpec('financial.analytics', frozenset({'financial'}), 'analytics:read'),
            'evidence.search': ToolSpec('evidence.search', frozenset({'legal', 'hr', 'sales', 'research'}), 'evidence:read'),
            'consequential.action': ToolSpec('consequential.action', frozenset({'manager'}), 'action:execute', consequential=True),
        }

    async def invoke(self, agent: AgentName | str, tool_name: str, request: AgentRequest) -> AgentOutput:
        spec = self.specs.get(tool_name)
        if spec is None or agent not in spec.allowed_agents:
            raise ToolPermissionError(f'{agent} is not allowed to use {tool_name}')
        if spec.required_permission not in request.permissions:
            raise ToolPermissionError(f'missing permission: {spec.required_permission}')
        if spec.consequential and request.approval_token is None:
            raise HumanApprovalRequired(f'human approval required for {tool_name}')
        handler = self.handlers.get(tool_name)
        if handler:
            return await handler(request)
        if tool_name == 'financial.analytics':
            return await self._financial(request)
        if tool_name == 'evidence.search':
            return AgentOutput(agent=agent, status='insufficient', errors=['evidence search adapter is not configured'])
        raise ToolPermissionError(f'no handler configured for {tool_name}')

    async def _financial(self, request: AgentRequest) -> AgentOutput:
        if self.financial_engine is None:
            return AgentOutput(agent='financial', status='insufficient', errors=['financial engine is not configured'])
        if not request.start_date or not request.end_date:
            return AgentOutput(agent='financial', status='rejected', errors=['start_date and end_date are required'])
        period = FinancialPeriod(date.fromisoformat(request.start_date), date.fromisoformat(request.end_date))
        report = await self.financial_engine.report(request.tenant_id, period, request.currency.upper())
        evidence = []
        for metric_name in ('revenue', 'expenses', 'net_profit', 'profit_margin', 'cash_flow'):
            metric = report[metric_name]
            evidence.append(EvidenceItem(
                evidence_id=f'financial:{metric_name}', source='financial_transactions', tenant_id=str(request.tenant_id),
                provenance=metric['provenance'], passage=f'{metric_name}={metric["value"]} {metric["currency"]}',
            ))
        return AgentOutput(
            agent='financial', status='completed', findings=[report], evidence=evidence,
            execution_metadata={'tool': 'financial.analytics', 'deterministic': True},
        )

    async def search(self, agent: AgentName, request: AgentRequest) -> AgentOutput:
        return await self.invoke(agent, 'evidence.search', request)
