import { z } from 'zod';
import { BrushToolSchema, HexRgbaColorSchema } from './stroke.js';

export const PairingDeviceRoleSchema = z.enum(['tablet', 'companion', 'mirror']);
export type PairingDeviceRole = z.infer<typeof PairingDeviceRoleSchema>;

export const PairingMessageSchema = z.discriminatedUnion('type', [
  z.object({
    type: z.literal('tool_state_update'),
    tool: BrushToolSchema.optional(),
    color: HexRgbaColorSchema.optional(),
    base_width: z.number().positive().optional(),
    opacity: z.number().min(0).max(1).optional(),
    active_layer_id: z.string().min(1).optional(),
    action: z.enum(['undo', 'redo', 'toggle_chrome']).optional(),
  }),
  z.object({
    type: z.literal('camera_drop'),
    asset_id: z.string().uuid(),
    perspective_cropped: z.boolean().default(true),
    background_removed: z.boolean().default(false),
    target_x: z.number().finite().optional(),
    target_y: z.number().finite().optional(),
  }),
  z.object({
    type: z.literal('laser_pointer'),
    x: z.number().finite(),
    y: z.number().finite(),
    color: HexRgbaColorSchema.default('#EF4444FF'),
    ttl_ms: z.number().int().min(200).max(5000).default(2000),
    active: z.boolean().default(true),
  }),
  z.object({
    type: z.literal('viewport_sync'),
    x: z.number().finite(),
    y: z.number().finite(),
    zoom: z.number().positive(),
    page_index: z.number().int().min(0).optional(),
  }),
]);

export type PairingMessage = z.infer<typeof PairingMessageSchema>;
