from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any, Sequence

import httpx

from .models import ChatMessage, QueryInfo, RetrievedEvidence


@dataclass(frozen=True)
class GenerationResult:
    answer: str
    citation_ids: list[str]
    insufficient: bool = False


class GroundedGenerator:
    def __init__(self, api_base: str | None, api_key: str | None, model: str, timeout: float = 60.0):
        self.api_base = api_base.rstrip('/') if api_base else None
        self.api_key, self.model, self.timeout = api_key, model, timeout

    async def generate(self, query: QueryInfo, context: str, history: Sequence[ChatMessage]) -> GenerationResult:
        if not self.api_base:
            raise RuntimeError('RAG LLM gateway is not configured')
        system = (
            'You are a strict enterprise RAG assistant. Answer only from the supplied evidence. '
            'Never invent facts, document names, pages, or citations. If evidence is insufficient, '
            'return insufficient=true and say the answer cannot be established. Cite evidence IDs exactly.'
        )
        messages: list[dict[str, str]] = [{'role': 'system', 'content': system}]
        messages.extend({'role': item.role, 'content': item.content} for item in history[-12:])
        messages.append({'role': 'user', 'content': (
            f'Query ({query.language}, {query.classification}): {query.normalized}\n\n'
            f'EVIDENCE:\n{context}\n\n'
            'Return JSON only: {"answer": string, "citation_ids": [string], "insufficient": boolean}.'
        )})
        headers = {'Content-Type': 'application/json'}
        if self.api_key:
            headers['Authorization'] = f'Bearer {self.api_key}'
        body = {
            'model': self.model, 'messages': messages, 'temperature': 0,
            'response_format': {'type': 'json_object'}, 'max_tokens': 1200,
        }
        async with httpx.AsyncClient(timeout=self.timeout) as client:
            response = await client.post(f'{self.api_base}/chat/completions', headers=headers, json=body)
            response.raise_for_status()
            payload = response.json()
        content = payload['choices'][0]['message']['content']
        data = json.loads(content) if isinstance(content, str) else content
        return GenerationResult(
            answer=str(data.get('answer', '')).strip(),
            citation_ids=[str(value) for value in data.get('citation_ids', [])],
            insufficient=bool(data.get('insufficient', False)),
        )
