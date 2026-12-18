import { z } from 'zod';

export const BrushToolSchema = z.enum([
  'technical_pen',
  'calligraphy_pen',
  'graphite_pencil',
  'highlighter',
  'watercolor_brush',
  'eraser_stroke',
  'eraser_partial',
  'smart_tape',
  'laser_pointer',
]);

export type BrushTool = z.infer<typeof BrushToolSchema>;

export const BlendModeSchema = z.enum([
  'normal',
  'multiply',
  'screen',
  'overlay',
]);

export type BlendMode = z.infer<typeof BlendModeSchema>;

export const PressureCurveSchema = z.enum([
  'linear',
  'logarithmic',
  'exponential',
]);

export type PressureCurve = z.infer<typeof PressureCurveSchema>;

export const BoundingBoxSchema = z
  .object({
    minX: z.number().finite(),
    minY: z.number().finite(),
    maxX: z.number().finite(),
    maxY: z.number().finite(),
  })
  .refine((b) => b.maxX >= b.minX && b.maxY >= b.minY, {
    message: 'Bounding box max coordinates must be >= min coordinates',
  });

export type BoundingBox = z.infer<typeof BoundingBoxSchema>;

/**
 * Parametric stroke sample point capturing full Xiaomi Focus Pen Pro telemetry:
 * - x, y: normalized page coordinates [0.0, 1.0] in notebook/document mode or world units in endless canvas
 * - p: pressure normalized to [0.0, 1.0] (backed by 16,384 hardware levels on Xiaomi Pad 8 Pro)
 * - tilt: stylus altitude/tilt in radians [0.0, pi/2]
 * - rot: barrel roll / orientation in radians [-pi, pi] or [0, 2pi]
 * - dt: delta timestamp in milliseconds relative to stroke.created_at
 */
export const StrokePointSchema = z.object({
  x: z.number().finite(),
  y: z.number().finite(),
  p: z.number().min(0).max(1),
  tilt: z.number().min(0).max(Math.PI / 2),
  rot: z.number().min(-Math.PI).max(2 * Math.PI),
  dt: z.number().int().min(0),
});

export type StrokePoint = z.infer<typeof StrokePointSchema>;

export const HexRgbaColorSchema = z
  .string()
  .regex(/^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$/, 'Expected #RRGGBB or #RRGGBBAA hex color');

export const StrokeSchema = z.object({
  stroke_id: z.string().min(1),
  layer_id: z.string().min(1),
  tool: BrushToolSchema,
  color: HexRgbaColorSchema,
  base_width: z.number().positive(),
  blend_mode: BlendModeSchema.default('normal'),
  created_at: z.number().int().positive(),
  audio_offset_ms: z.number().int().min(0).nullable().optional(),
  bbox: BoundingBoxSchema,
  points: z.array(StrokePointSchema).min(1),
});

export type Stroke = z.infer<typeof StrokeSchema>;

export const LayerKindSchema = z.enum([
  'ink',
  'document_background',
  'ai_notes',
  'portal',
  'smart_tape',
  'grid',
]);

export type LayerKind = z.infer<typeof LayerKindSchema>;

export const LayerSchema = z.object({
  layer_id: z.string().min(1),
  name: z.string().min(1).max(120),
  kind: LayerKindSchema.default('ink'),
  order: z.number().int().min(0),
  visible: z.boolean().default(true),
  locked: z.boolean().default(false),
  opacity: z.number().min(0).max(1).default(1),
  blend_mode: BlendModeSchema.default('normal'),
  alpha_lock: z.boolean().default(false),
  clipping_mask: z.boolean().default(false),
  is_reference_layer: z.boolean().default(false),
});

export type Layer = z.infer<typeof LayerSchema>;

export function computeStrokeBoundingBox(points: readonly StrokePoint[]): BoundingBox {
  if (points.length === 0) {
    throw new Error('Cannot compute bounding box for empty point array');
  }
  let minX = Number.POSITIVE_INFINITY;
  let minY = Number.POSITIVE_INFINITY;
  let maxX = Number.NEGATIVE_INFINITY;
  let maxY = Number.NEGATIVE_INFINITY;
  for (const pt of points) {
    if (pt.x < minX) minX = pt.x;
    if (pt.y < minY) minY = pt.y;
    if (pt.x > maxX) maxX = pt.x;
    if (pt.y > maxY) maxY = pt.y;
  }
  return { minX, minY, maxX, maxY };
}
