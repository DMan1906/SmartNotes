import { z } from 'zod';
import { BoundingBoxSchema } from './stroke.js';

export const DocumentModeSchema = z.enum(['notebook', 'sketch', 'drawing']);
export type DocumentMode = z.infer<typeof DocumentModeSchema>;

export const LocaleSchema = z.enum(['en', 'ro']);
export type Locale = z.infer<typeof LocaleSchema>;

export const PageTemplateSchema = z.enum([
  'blank',
  'lined',
  'grid',
  'dotted',
  'cornell',
  'music',
  'isometric_30',
  'custom',
]);
export type PageTemplate = z.infer<typeof PageTemplateSchema>;

export const AssetKindSchema = z.enum(['pdf', 'docx', 'odt', 'image', 'audio']);
export type AssetKind = z.infer<typeof AssetKindSchema>;

export const DocumentPageSchema = z.object({
  id: z.string().uuid(),
  document_id: z.string().uuid(),
  page_index: z.number().int().min(0),
  width_pt: z.number().positive().default(595.28), // A4 width in PostScript points
  height_pt: z.number().positive().default(841.89), // A4 height in PostScript points
  template: PageTemplateSchema.default('dotted'),
  margin_left_ratio: z.number().min(0).max(0.6).default(0),
  margin_right_ratio: z.number().min(0).max(0.6).default(0),
  source_asset_id: z.string().uuid().nullable().optional(),
  source_page_number: z.number().int().min(1).nullable().optional(),
});
export type DocumentPage = z.infer<typeof DocumentPageSchema>;

export const CanvasSceneSchema = z.object({
  id: z.string().uuid(),
  document_id: z.string().uuid(),
  name: z.string().min(1).max(120),
  sort_order: z.number().int().min(0).default(0),
  x: z.number().finite(),
  y: z.number().finite(),
  width: z.number().positive(),
  height: z.number().positive(),
});
export type CanvasScene = z.infer<typeof CanvasSceneSchema>;

export const PortalBlockSchema = z.object({
  portal_id: z.string().min(1),
  source_document_id: z.string().uuid(),
  source_page_index: z.number().int().min(0).nullable().optional(),
  source_region: BoundingBoxSchema,
  target_bbox: BoundingBoxSchema,
});
export type PortalBlock = z.infer<typeof PortalBlockSchema>;

export const SmartTapeSchema = z.object({
  tape_id: z.string().min(1),
  layer_id: z.string().min(1),
  bbox: BoundingBoxSchema,
  revealed: z.boolean().default(false),
  color: z.string().default('#8B5CF6CC'),
});
export type SmartTape = z.infer<typeof SmartTapeSchema>;

export const DocumentSchema = z.object({
  id: z.string().uuid(),
  owner_id: z.string().uuid(),
  title: z.string().min(1).max(200),
  mode: DocumentModeSchema,
  default_template: PageTemplateSchema.default('dotted'),
  is_archived: z.boolean().default(false),
  created_at: z.string().datetime(),
  updated_at: z.string().datetime(),
});
export type Document = z.infer<typeof DocumentSchema>;

export const CreateDocumentRequestSchema = z.object({
  title: z.string().trim().min(1).max(200),
  mode: DocumentModeSchema,
  default_template: PageTemplateSchema.optional().default('dotted'),
  initial_page_count: z.number().int().min(1).max(50).optional().default(1),
});
export type CreateDocumentRequest = z.infer<typeof CreateDocumentRequestSchema>;

export const UpdateDocumentRequestSchema = z.object({
  title: z.string().trim().min(1).max(200).optional(),
  default_template: PageTemplateSchema.optional(),
  is_archived: z.boolean().optional(),
});
export type UpdateDocumentRequest = z.infer<typeof UpdateDocumentRequestSchema>;
