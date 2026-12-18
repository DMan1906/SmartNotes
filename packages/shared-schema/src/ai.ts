import { z } from 'zod';
import { LocaleSchema } from './document.js';

export const ExplainModeSchema = z.enum(['intuitive', 'step_by_step', 'audit_fix']);
export type ExplainMode = z.infer<typeof ExplainModeSchema>;

export const SourceRefSchema = z.discriminatedUnion('type', [
  z.object({
    type: z.literal('canvas_region'),
    cluster_id: z.string().min(1),
    x: z.number().finite(),
    y: z.number().finite(),
    zoom: z.number().positive(),
  }),
  z.object({
    type: z.literal('notebook_page'),
    page_index: z.number().int().min(0),
    y_norm: z.number().min(0).max(1),
  }),
]);
export type SourceRef = z.infer<typeof SourceRefSchema>;

export const SummaryKeyPointSchema = z.object({
  text: z.string().min(1),
  source_ref: SourceRefSchema,
});

export const SummaryFormulaOrDecisionSchema = z.object({
  label: z.string().min(1),
  expression_or_summary: z.string().min(1),
  source_ref: SourceRefSchema,
});

export const SummaryActionItemSchema = z.object({
  task: z.string().min(1),
  done: z.boolean().default(false),
  source_ref: SourceRefSchema,
});

export const AISummarizeScopeSchema = z.enum([
  'selection',
  'page',
  'full_document',
  'diff_since',
]);
export type AISummarizeScope = z.infer<typeof AISummarizeScopeSchema>;

export const AISummarizeResponseSchema = z.object({
  document_id: z.string().min(1),
  scope: AISummarizeScopeSchema,
  generated_at: z.string().datetime(),
  title: z.string().min(1),
  key_points: z.array(SummaryKeyPointSchema),
  formulas_and_decisions: z.array(SummaryFormulaOrDecisionSchema),
  action_items: z.array(SummaryActionItemSchema),
  provider: z.string().optional(),
});
export type AISummarizeResponse = z.infer<typeof AISummarizeResponseSchema>;

export const AIExplainRequestSchema = z.object({
  document_id: z.string().min(1),
  mode: ExplainModeSchema,
  locale: LocaleSchema.default('ro'),
  selection_ocr_text: z.string().optional(),
  selection_image_base64: z.string().optional(),
  neighbor_context: z.array(z.string()).default([]),
  document_summary: z.string().optional(),
  source_ref: SourceRefSchema,
});
export type AIExplainRequest = z.infer<typeof AIExplainRequestSchema>;

export const CrossNoteReferenceSchema = z.object({
  document_id: z.string().min(1),
  document_title: z.string().min(1),
  excerpt: z.string().min(1),
  similarity_score: z.number().min(0).max(1),
  source_ref: SourceRefSchema.optional(),
});

export const AIExplainResponseSchema = z.object({
  document_id: z.string().min(1),
  mode: ExplainModeSchema,
  title: z.string().min(1),
  explanation_markdown: z.string().min(1),
  detected_issues: z.array(z.string()).default([]),
  cross_note_references: z.array(CrossNoteReferenceSchema).default([]),
  provider: z.string().min(1),
  generated_at: z.string().datetime(),
});
export type AIExplainResponse = z.infer<typeof AIExplainResponseSchema>;
