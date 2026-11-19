from __future__ import annotations

import asyncio
import logging
import operator
import time
from datetime import datetime, timezone
from typing import Callable
from uuid import uuid4

from langgraph.checkpoint.memory import MemorySaver
from langgraph.graph import END, START, StateGraph

from .models import AgentName, AgentOutput, AgentPolicy, AgentRequest, ValidatedReport, WorkflowState
from .tools import HumanApprovalRequired, ToolPermissionError, ToolRegistry

logger = logging.getLogger(__name__)


class MultiAgentWorkflow:
    """Controlled LangGraph orchestration; all domain access is through ToolRegistry."""

    def __init__(self, registry: ToolRegistry, policy: AgentPolicy | None = None):
        self.registry = registry
        self.policy = policy or AgentPolicy()
        builder = StateGraph(WorkflowState)
        builder.add_node('manager', self._manager)
        for agent in ('financial', 'legal', 'hr', 'sales', 'research'):
            builder.add_node(agent, self._agent_node(agent))
            builder.add_edge(agent, 'evidence_validator')
        builder.add_node('evidence_validator', self._evidence_validator)
        builder.add_edge(START, 'manager')
        builder.add_conditional_edges('manager', self._route, {
            'financial': 'financial', 'legal': 'legal', 'hr': 'hr', 'sales': 'sales',
            'research': 'research', 'evidence_validator': 'evidence_validator',
        })
        builder.add_edge('evidence_validator', END)
        self.graph = builder.compile(checkpointer=MemorySaver())

    @staticmethod
    def _request(state: WorkflowState) -> AgentRequest:
        return AgentRequest.model_validate(state['request'])

    @staticmethod
    def _classify(query: str) -> list[str]:
        text = query.lower()
        selected: list[str] = []
        financial_terms = ('revenue', 'expense', 'profit', 'cash flow', 'financial', 'إيراد', 'مصروف', 'ربح', 'تدفق نقدي', 'مالي')
        for agent, terms in {
            'financial': financial_terms,
            'legal': ('contract', 'legal', 'law', 'عقد', 'قانون'),
            'hr': ('employee', 'salary', 'hr', 'موظف', 'راتب', 'موارد بشرية'),
            'sales': ('sales', 'customer', 'بيع', 'عميل', 'مبيعات'),
            'research': ('research', 'benchmark', 'بحث', 'مقارنة السوق'),
        }.items():
            if any(term in text for term in terms):
                selected.append(agent)
        return selected or ['research']

    async def _manager(self, state: WorkflowState) -> dict:
        request = self._request(state)
        selected = self._classify(request.query)
        return {
            'selected_agents': selected,
            'execution_log': [{
                'stage': 'manager', 'status': 'completed', 'selected_agents': selected,
                'system_instruction': 'classify and route only; no domain tool access',
                'timestamp': datetime.now(timezone.utc).isoformat(),
            }],
        }

    @staticmethod
    def _route(state: WorkflowState) -> list[str]:
        selected = state.get('selected_agents', [])
        return selected or ['evidence_validator']

    def _agent_node(self, agent: AgentName) -> Callable:
        async def node(state: WorkflowState) -> dict:
            request = self._request(state)
            started = time.perf_counter()
            output: AgentOutput | None = None
            last_error: str | None = None
            for attempt in range(self.policy.retries + 1):
                try:
                    tool = 'financial.analytics' if agent == 'financial' else 'evidence.search'
                    output = await asyncio.wait_for(self.registry.invoke(agent, tool, request), timeout=self.policy.timeout_seconds)
                    output.execution_metadata = {
                        **output.execution_metadata, 'attempt': attempt + 1,
                        'timeout_seconds': self.policy.timeout_seconds,
                    }
                    break
                except (ToolPermissionError, HumanApprovalRequired) as exc:
                    last_error = str(exc)
                    output = AgentOutput(agent=agent, status='rejected', errors=[last_error])
                    break
                except Exception as exc:  # retry only bounded agent failures
                    last_error = str(exc)
                    if attempt == self.policy.retries:
                        output = AgentOutput(agent=agent, status='failed', errors=[last_error])
            assert output is not None
            event = {
                'stage': agent, 'status': output.status, 'duration_ms': round((time.perf_counter() - started) * 1000, 2),
                'attempts': output.execution_metadata.get('attempt', self.policy.retries + 1),
                'error': last_error, 'tenant_id': str(request.tenant_id),
            }
            logger.info('agent_execution %s', event)
            return {'outputs': [output.model_dump()], 'execution_log': [event]}
        return node

    async def _evidence_validator(self, state: WorkflowState) -> dict:
        request = self._request(state)
        accepted_findings: list[dict] = []
        accepted_evidence = []
        rejected: list[str] = []
        for raw in state.get('outputs', []):
            output = AgentOutput.model_validate(raw)
            if output.status != 'completed':
                rejected.append(output.agent)
                continue
            if not output.evidence:
                rejected.append(output.agent)
                continue
            invalid = [item for item in output.evidence if item.tenant_id != str(request.tenant_id) or not item.provenance]
            if invalid:
                rejected.append(output.agent)
                continue
            accepted_findings.extend(output.findings)
            accepted_evidence.extend(output.evidence)
        status = 'validated' if accepted_findings and not rejected else ('partial' if accepted_findings else 'rejected')
        validator_event = {
            'stage': 'evidence_validator', 'status': status, 'accepted_evidence': len(accepted_evidence),
            'rejected_outputs': rejected, 'timestamp': datetime.now(timezone.utc).isoformat(),
        }
        report = ValidatedReport(
            status=status, findings=accepted_findings, evidence=accepted_evidence,
            rejected_outputs=rejected, execution_log=state.get('execution_log', []) + [validator_event],
        )
        return {'validation': report.model_dump(), 'execution_log': [validator_event]}

    async def run(self, request: AgentRequest, thread_id: str | None = None) -> ValidatedReport:
        run_id = thread_id or str(uuid4())
        result = await self.graph.ainvoke(
            {'request': request.model_dump(), 'outputs': [], 'execution_log': []},
            config={'configurable': {'thread_id': run_id}},
        )
        return ValidatedReport.model_validate(result['validation'])
