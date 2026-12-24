// Deterministic provider SSE fixtures shared by the pi-ai stream tests.
const item = {
  id: 'message-one', type: 'message', role: 'assistant', status: 'completed', phase: 'final_answer',
  content: [{ type: 'output_text', text: 'A', annotations: [] }],
};

export function piAiSse(api) {
  const rows = api === 'openai-completions' ? [
    { id: 'chatcmpl-fixture', object: 'chat.completion.chunk', created: 1, model: 'fixture-model',
      choices: [{ index: 0, delta: { role: 'assistant', content: '' }, finish_reason: null }] },
    { id: 'chatcmpl-fixture', object: 'chat.completion.chunk', created: 1, model: 'fixture-model',
      choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] },
  ] : [
    { type: 'response.created', sequence_number: 0,
      response: { object: 'response', id: 'one', status: 'in_progress', output: [] } },
    { type: 'response.output_item.added', sequence_number: 1, output_index: 0,
      item: { ...item, status: 'in_progress', content: [] } },
    { type: 'response.output_text.delta', sequence_number: 2, item_id: item.id, output_index: 0,
      content_index: 0, delta: 'A' },
    { type: 'response.output_item.done', sequence_number: 3, output_index: 0, item },
    { type: 'response.completed', sequence_number: 4,
      response: { object: 'response', id: 'one', status: 'completed', output: [item] } },
  ];
  const body = rows.map(row => `event: ${row.type ?? 'chunk'}\ndata: ${JSON.stringify(row)}\n\n`).join('')
    + (api === 'openai-completions' ? 'data: [DONE]\n\n' : '');
  return new Response(body, { headers: { 'content-type': 'text/event-stream' } });
}
