# Phase 5 — Advanced Enterprise RAG

## Pipeline

`POST /api/v1/chat` runs query normalization and language detection, classifies the query as factual, analytical, comparative, or summarization, retrieves dense Qdrant candidates and tenant-scoped BM25 candidates, fuses them with reciprocal rank fusion, reranks them, compresses context, and calls a configurable OpenAI-compatible LLM gateway. The default generation candidate is `Qwen/Qwen2.5-7B-Instruct`; the gateway URL and key are configuration values and are never committed.

The `BAAI/bge-reranker-v2-m3` candidate is loaded lazily only when `RAG_USE_RERANKER_MODEL=true`. The default is a deterministic lexical reranker so local tests and CPU-only deployments do not download additional weights. This switch should be enabled after a benchmark on the target hardware.

## Grounding and citation policy

Every retrieved item is tenant-scoped. The service will return `لا يمكن للنظام إثبات الإجابة من الأدلة المصرح بها والمتاحة.` when the evidence threshold is not met, when the generator reports insufficient evidence, or when no valid citation is returned. A citation is constructed only from an evidence item that was retrieved by the service; arbitrary document IDs, page numbers, or passages returned by an LLM are discarded.

The response includes `answer`, `citations`, `evidence`, query metadata, and evaluation metadata. Each citation contains `document_id`, `document_name`, `page_number`, and `source_passage`. For non-paginated sources such as spreadsheets, `page_number` is `null` and `sheet_name` identifies the source location; the service never invents a page number.

## Endpoint

```http
POST /api/v1/chat
X-Tenant-Id: <tenant UUID>
Content-Type: application/json

{
  "query": "What was the revenue?",
  "conversation_id": "optional-client-conversation-id",
  "messages": [{"role": "user", "content": "Earlier question"}],
  "department_id": "optional-department-UUID"
}
```

The API limits conversation history to `RAG_CONVERSATION_MAX_MESSAGES`. This phase keeps history request-scoped; a future phase can persist conversations with tenant RLS and retention controls.

## Evaluation

`backend/app/rag/evaluation.py` provides a regression dataset fixture in Arabic and English and metrics for Recall@K, MRR, and nDCG. Citation accuracy is the ratio of valid evidence IDs among IDs mentioned in an answer. Faithfulness is a conservative lexical overlap score between the answer and cited passages, not a substitute for human review. Answer correctness is exposed as a measurable field and should be completed with a labeled QA set and an LLM/human judge in staging.

Live quality and throughput measurements require the selected embedding/reranker weights, a running Qdrant instance, and a configured LLM gateway. The automated test suite uses fakes to verify grounding, tenant boundaries, bilingual preprocessing, hybrid ranking, and fabricated-citation rejection without network calls.
