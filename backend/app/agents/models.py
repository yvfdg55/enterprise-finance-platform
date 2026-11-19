from __future__ import annotations

from dataclasses import dataclass
import operator
from typing import Annotated, Any, Literal, TypedDict
from uuid import UUID

from pydantic import BaseModel, Field


AgentName = Literal['financial', 'legal', 'hr', 'sales', 'research', 'evidence_validator']

SYSTEM_INSTRUCTIONS: dict[str, str] = {
    'manager': 'Classify the request, select only necessary agents, and never perform domain calculations or bypass permissions.',
    'financial': 'Analyze financial data only through approved deterministic analytics tools. Never delegate arithmetic to an LLM.',
    'legal': 'Review authorized legal evidence only. Do not give legal advice beyond retrieved evidence and do not access financial or HR records.',
    'hr': 'Analyze authorized HR evidence only. Minimize personal data and do not access legal, sales, or financial tools.',
    'sales': 'Analyze authorized sales evidence only. Do not access HR, legal, or unrestricted database tools.',
    'research': 'Research only through approved retrieval tools and return source-backed findings. Never invent sources.',
    'evidence_validator': 'Reject outputs without tenant-scoped evidence, provenance, or permission-compliant tool execution.',
}


class AgentRequest(BaseModel):
    query: str = Field(min_length=1, max_length=4000)
    tenant_id: UUID
    start_date: str | None = None
    end_date: str | None = None
    currency: str = Field(default='USD', min_length=3, max_length=3)
    permissions: frozenset[str] = frozenset()
    approval_token: str | None = None


class EvidenceItem(BaseModel):
    evidence_id: str
    source: str
    tenant_id: str
    provenance: dict[str, Any]
    passage: str | None = None


class AgentOutput(BaseModel):
    agent: AgentName
    status: Literal['completed', 'rejected', 'failed', 'insufficient']
    findings: list[dict[str, Any]] = Field(default_factory=list)
    evidence: list[EvidenceItem] = Field(default_factory=list)
    errors: list[str] = Field(default_factory=list)
    execution_metadata: dict[str, Any] = Field(default_factory=dict)


class ValidatedReport(BaseModel):
    status: Literal['validated', 'rejected', 'partial']
    findings: list[dict[str, Any]] = Field(default_factory=list)
    evidence: list[EvidenceItem] = Field(default_factory=list)
    rejected_outputs: list[str] = Field(default_factory=list)
    execution_log: list[dict[str, Any]] = Field(default_factory=list)


class WorkflowState(TypedDict, total=False):
    request: dict[str, Any]
    selected_agents: list[str]
    outputs: Annotated[list[dict[str, Any]], operator.add]
    validation: dict[str, Any]
    execution_log: Annotated[list[dict[str, Any]], operator.add]


@dataclass(frozen=True)
class AgentPolicy:
    timeout_seconds: float = 20.0
    retries: int = 1


@dataclass(frozen=True)
class ToolSpec:
    name: str
    allowed_agents: frozenset[str]
    required_permission: str
    consequential: bool = False
