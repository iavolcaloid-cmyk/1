package fr.mysterecolor.royal;

import android.annotation.TargetApi;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;

/**
 * Draws the colour layer with smooth, anti-aliased edges instead of pixel steps, and gives it
 * the look of paint, felt-tip or coloured pencil. Runs on the graphics chip (Android 13+).
 *
 * Edges: around each screen point the four nearest image pixels vote for their colour, weighted
 * by distance; the boundary between two colours is where their votes are equal, which follows a
 * smooth curve instead of the pixel staircase.
 */
@TargetApi(33)
final class SmoothPaint {

    private static final String SRC =
            "uniform shader img;\n"
          + "uniform float2 size;\n"
          + "uniform float2 origin;\n"
          + "uniform float aa;\n"
          + "uniform float mode;\n"
          + "uniform float3 paper;\n"
          + "half4 tex(float2 t) { return img.eval(clamp(t, float2(0.5), size - float2(0.5))); }\n"
          + "float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }\n"
          + "float vnoise(float2 p) {\n"
          + "  float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);\n"
          + "  float a = hash(i), b = hash(i + float2(1, 0)), c = hash(i + float2(0, 1)), d = hash(i + float2(1, 1));\n"
          + "  return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);\n"
          + "}\n"
          + "float eq(half4 a, half4 b) { return distance(a, b) < 0.004 ? 1.0 : 0.0; }\n"
          + "half4 main(float2 p) {\n"
          + "  float2 q = p - origin - float2(0.5);\n"
          + "  float2 i = floor(q); float2 f = q - i;\n"
          + "  half4 c0 = tex(i + float2(0.5, 0.5)); half4 c1 = tex(i + float2(1.5, 0.5));\n"
          + "  half4 c2 = tex(i + float2(0.5, 1.5)); half4 c3 = tex(i + float2(1.5, 1.5));\n"
          + "  half4 cand[4]; cand[0] = c0; cand[1] = c1; cand[2] = c2; cand[3] = c3;\n"
          + "  float sc[4]; sc[0] = 0; sc[1] = 0; sc[2] = 0; sc[3] = 0; float tot = 0;\n"
          + "  for (int dy = -1; dy <= 2; dy++) {\n"
          + "    for (int dx = -1; dx <= 2; dx++) {\n"
          + "      float2 d = float2(dx, dy) - f;\n"
          + "      float w = exp(-dot(d, d) * 0.69);\n"
          + "      half4 c = tex(i + float2(dx, dy) + float2(0.5));\n"
          + "      tot += w;\n"
          + "      for (int k = 0; k < 4; k++) sc[k] += w * eq(c, cand[k]);\n"
          + "    }\n"
          + "  }\n"
          + "  half4 best = c0; float bs = sc[0];\n"
          + "  for (int k = 1; k < 4; k++) { if (sc[k] > bs) { best = cand[k]; bs = sc[k]; } }\n"
          + "  half4 sec = best; float ss = -1.0;\n"
          + "  for (int k = 0; k < 4; k++) { if (eq(cand[k], best) < 0.5 && sc[k] > ss) { sec = cand[k]; ss = sc[k]; } }\n"
          + "  bs /= tot; if (ss >= 0.0) ss /= tot;\n"
          + "  half4 col = best;\n"
          + "  if (ss >= 0.0) {\n"
          + "    float t = 0.5 + 0.5 * clamp((bs - ss) / max(aa * 0.9, 0.0001), 0.0, 1.0);\n"
          + "    col = mix(sec, best, t);\n"
          + "  }\n"
          + "  if (col.a < 0.002) return half4(0);\n"
          + "  float3 rgb = col.rgb / col.a;\n"
          + "  float2 r = float2(dot(p, float2(0.82, 0.57)), dot(p, float2(-0.57, 0.82)));\n"
          + "  if (mode < 0.5) {\n"
          // paint: flat, with a barely visible brushed variation
          + "    float n = vnoise(p * 0.06) * 0.6 + vnoise(p * 0.35) * 0.4;\n"
          + "    rgb *= 0.975 + 0.04 * n;\n"
          + "  } else if (mode < 1.5) {\n"
          // felt-tip: saturated ink, soft lengthwise streaks
          + "    float n = vnoise(float2(r.x * 0.025, r.y * 0.45)) * 0.7 + vnoise(p * 0.9) * 0.3;\n"
          + "    rgb = mix(rgb, rgb * 0.86, n * 0.45);\n"
          + "  } else {\n"
          // coloured pencil: the paper grain shows through the lead
          + "    float g = vnoise(float2(r.x * 0.18, r.y * 1.1)) * 0.6 + hash(floor(p * 1.5)) * 0.4;\n"
          + "    rgb = mix(rgb, paper, smoothstep(0.42, 0.95, g) * 0.6);\n"
          + "  }\n"
          + "  return half4(half3(rgb) * col.a, col.a);\n"
          + "}\n";

    private final RuntimeShader[] shaders;
    private final Paint paint = new Paint();
    private final RectF dst = new RectF();
    private final float pr, pg, pb;
    /** 0 = peinture, 1 = feutre, 2 = crayon. */
    int mode = 1;

    SmoothPaint(Tiles t, int paper) {
        pr = Color.red(paper) / 255f;
        pg = Color.green(paper) / 255f;
        pb = Color.blue(paper) / 255f;
        shaders = new RuntimeShader[t.tiles.length];
        for (int k = 0; k < shaders.length; k++) {
            RuntimeShader r = new RuntimeShader(SRC);
            r.setFloatUniform("size", t.tiles[k].getWidth(), t.tiles[k].getHeight());
            r.setFloatUniform("origin", (k % t.cols) * Tiles.SIZE, (k / t.cols) * Tiles.SIZE);
            r.setFloatUniform("paper", pr, pg, pb);
            bind(r, t, k);
            shaders[k] = r;
        }
    }

    private static void bind(RuntimeShader r, Tiles t, int k) {
        BitmapShader b = new BitmapShader(t.tiles[k], Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        b.setFilterMode(BitmapShader.FILTER_MODE_NEAREST);
        r.setInputShader("img", b);
        t.changed[k] = false;
    }

    /** visible: image rectangle on screen; aa: image pixels per screen pixel. */
    void draw(Canvas c, Tiles t, RectF visible, float aa) {
        for (int ty = 0; ty < t.rows; ty++) {
            float top = ty * Tiles.SIZE;
            if (top > visible.bottom || top + Tiles.SIZE < visible.top) continue;
            for (int tx = 0; tx < t.cols; tx++) {
                float left = tx * Tiles.SIZE;
                if (left > visible.right || left + Tiles.SIZE < visible.left) continue;
                int k = ty * t.cols + tx;
                RuntimeShader r = shaders[k];
                if (t.changed[k]) bind(r, t, k);
                r.setFloatUniform("aa", aa);
                r.setFloatUniform("mode", mode);
                paint.setShader(r);
                dst.set(left, top, left + t.tiles[k].getWidth(), top + t.tiles[k].getHeight());
                c.drawRect(dst, paint);
            }
        }
        paint.setShader(null);
    }
}
