import { describe, expect, it } from 'vitest';
import {
  AISummarizeResponseSchema,
  computeStrokeBoundingBox,
  PairingMessageSchema,
  StrokeSchema,
} from './index.js';

describe('@smart-notes/shared-schema', () => {
  it('validates canonical normalized parametric stroke contract', () => {
    const stroke = StrokeSchema.parse({
      stroke_id: 'str_01JEXAMPLE',
      layer_id: 'lyr_main',
      tool: 'calligraphy_pen',
      color: '#A855F7FF',
      base_width: 0.004,
      blend_mode: 'normal',
      created_at: 1765874820123,
      audio_offset_ms: 142500,
      bbox: { minX: 0.12, minY: 0.24, maxX: 0.45, maxY: 0.29 },
      points: [
        { x: 0.1201, y: 0.245, p: 0.412, tilt: 0.31, rot: 1.12, dt: 0 },
        { x: 0.1245, y: 0.2462, p: 0.589, tilt: 0.33, rot: 1.15, dt: 8 },
      ],
    });

    expect(stroke.points).toHaveLength(2);
    const computed = computeStrokeBoundingBox(stroke.points);
    expect(computed.minX).toBeCloseTo(0.1201);
    expect(computed.maxY).toBeCloseTo(0.2462);
  });

  it('rejects out-of-range stylus pressure values', () => {
    const result = StrokeSchema.safeParse({
      stroke_id: 'str_bad',
      layer_id: 'lyr_main',
      tool: 'technical_pen',
      color: '#8B5CF6FF',
      base_width: 0.003,
      created_at: 1765874820123,
      bbox: { minX: 0, minY: 0, maxX: 1, maxY: 1 },
      points: [{ x: 0.5, y: 0.5, p: 1.5, tilt: 0.1, rot: 0, dt: 0 }],
    });
    expect(result.success).toBe(false);
  });

  it('validates AI Summarize response with canvas and notebook spatial deep-links', () => {
    const summary = AISummarizeResponseSchema.parse({
      document_id: 'doc_9821',
      scope: 'full_document',
      generated_at: '2026-12-16T10:48:00Z',
      title: 'Rezumat document',
      key_points: [
        {
          text: 'Rezumat concis al ideii principale.',
          source_ref: {
            type: 'canvas_region',
            cluster_id: 'cls_04',
            x: 1420,
            y: 860,
            zoom: 1.4,
          },
        },
      ],
      formulas_and_decisions: [],
      action_items: [
        {
          task: 'Acțiune concretă extrasă din notițe',
          done: false,
          source_ref: {
            type: 'notebook_page',
            page_index: 3,
            y_norm: 0.42,
          },
        },
      ],
    });

    expect(summary.key_points[0].source_ref.type).toBe('canvas_region');
    expect(summary.action_items[0].source_ref.type).toBe('notebook_page');
  });

  it('validates pairing messages for companion dock and laser pointer', () => {
    const msg = PairingMessageSchema.parse({
      type: 'laser_pointer',
      x: 420.5,
      y: 180.2,
    });
    expect(msg.type).toBe('laser_pointer');
    if (msg.type === 'laser_pointer') {
      expect(msg.ttl_ms).toBe(2000);
    }
  });
});
