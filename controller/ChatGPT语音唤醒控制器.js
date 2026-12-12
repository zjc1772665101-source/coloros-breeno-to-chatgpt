"ui";

// ============================================================================
// Voice Assistant Control — True Optical Frameless Liquid Glass
// 核心光学实现（Android 13+ / API 33+ 原生 GPU RuntimeShader AGSL）：
//   - 真正无边框、零白边：边缘平滑消融，靠透镜体积折射、柔和落影与内部焦散自然立起
//   - 自定义壁纸真实 Snell 透镜折射 + 微量 RGB 物理色散（setInputShader 实时采样背后壁纸，滚动跟随折射）
//   - 内部体散射（Subsurface Scattering）+ 柔和流动焦散（Caustics）
//   - 全页统一高通透玻璃选中态（彻底告别实心黑/白塑料块）
// 依赖：Shizuku 已运行并授权给 AutoJs6；核心脚本 /data/local/tmp/breeno2chatgpt.sh
// ============================================================================

const LG_SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";
const SHIZUKU_PKG = "moe.shizuku.privileged.api";
const SHIZUKU_START_ACTION = "moe.shizuku.privileged.api.START";
const BG_CACHE_PATH = new java.io.File(context.getFilesDir(), "breeno2chatgpt-wallpaper.jpg").getAbsolutePath();
const REQ_PICK_BG = 10421;
let isDestroyed = false;

function runUi(action) {
    if (!isDestroyed) ui.run(() => { if (!isDestroyed) action(); });
}

function postUi(action, delay) {
    if (!isDestroyed) ui.post(() => { if (!isDestroyed) action(); }, delay);
}

const LGColor = android.graphics.Color;
const LGView = android.view.View;
const LGMotionEvent = android.view.MotionEvent;
const LGPaint = android.graphics.Paint;
const LGShader = android.graphics.Shader;
const LGBitmapShader = android.graphics.BitmapShader;
const LGMatrix = android.graphics.Matrix;
const LGGradient = android.graphics.drawable.GradientDrawable;
const LGLayer = android.graphics.drawable.LayerDrawable;
const LGClipDrawable = android.graphics.drawable.ClipDrawable;
const LGDrawable = android.graphics.drawable.Drawable;
const LGPixelFormat = android.graphics.PixelFormat;
const LGBuild = android.os.Build;
const LGArray = java.lang.reflect.Array;
const LGValueAnimator = android.animation.ValueAnimator;
const LGDecelerate = android.view.animation.DecelerateInterpolator;
const LGLinearInterp = android.view.animation.LinearInterpolator;
const LGGravity = android.view.Gravity;
const LGBitmapFactory = android.graphics.BitmapFactory;
const LGBitmap = android.graphics.Bitmap;
const LGCanvas = android.graphics.Canvas;
const LGIntent = android.content.Intent;
const LG_DM = context.getResources().getDisplayMetrics();
const LG_DENSITY = LG_DM.density;
const HAS_AGSL = LGBuild.VERSION.SDK_INT >= 33;

function dp(v) {
    return Math.round(v * LG_DENSITY);
}

function dpf(v) {
    return v * LG_DENSITY;
}

function toIntColors(hexList) {
    const arr = LGArray.newInstance(java.lang.Integer.TYPE, hexList.length);
    for (let i = 0; i < hexList.length; i++) {
        LGArray.setInt(arr, i, LGColor.parseColor(hexList[i]));
    }
    return arr;
}

function toDrawableArray(list) {
    const arr = LGArray.newInstance(LGDrawable, list.length);
    for (let i = 0; i < list.length; i++) {
        LGArray.set(arr, i, list[i]);
    }
    return arr;
}

// ---------- AGSL 1：纯净单色建筑光影底（无壁纸时使用，极简克制零花哨） ----------
const AGSL_BACKDROP = [
    "uniform float2 uRes;",
    "uniform float uTime;",
    "uniform float uDark;",
    "half4 main(float2 fragCoord) {",
    "  float2 uv = fragCoord / uRes;",
    "  float t = uTime * 0.14;",
    "  float arc1 = exp(-pow((uv.x * 0.62 + uv.y * 0.48 - 0.50 - 0.04 * sin(t)) / 0.34, 2.0));",
    "  float arc2 = exp(-pow((uv.x * 0.38 - uv.y * 0.58 + 0.34 + 0.03 * cos(t * 0.7)) / 0.36, 2.0));",
    "  if (uDark > 0.5) {",
    "    float3 base = mix(float3(0.032, 0.036, 0.048), float3(0.064, 0.072, 0.094), uv.y);",
    "    float3 col = base + float3(0.10, 0.12, 0.16) * (arc1 * 0.52 + arc2 * 0.28);",
    "    return half4(col, 1.0);",
    "  } else {",
    "    float3 base = mix(float3(0.845, 0.864, 0.892), float3(0.790, 0.816, 0.854), uv.y);",
    "    float3 col = mix(base, float3(0.965, 0.975, 0.99), clamp(arc1 * 0.42 + arc2 * 0.22, 0.0, 0.58));",
    "    return half4(col, 1.0);",
    "  }",
    "}"
].join("\n");

// ---------- AGSL 2：超薄平整无框现代液态玻璃（高清纹理 + GPU 13点圆盘丝滑高斯模糊 + Snell 折射 + 焦散） ----------
const AGSL_TRUE_LIQUID_GLASS = [
    "uniform shader uBgTex;",    // 高清壁纸采样层（无马赛克）
    "uniform float2 uRes;",      // 当前卡片宽高
    "uniform float2 uOffset;",   // 当前卡片相对壁纸左上角的实时坐标（滚动同步）
    "uniform float2 uScreenRes;",// 壁纸真实全屏像素尺寸（防止边缘 CLAMP 拉丝）
    "uniform float uRadius;",    // 超大连续圆角半径
    "uniform float uTime;",
    "uniform float uDark;",      // 1=深色曜石, 0=浅色晨雾
    "uniform float uHasBg;",     // 1=壁纸折射模式, 0=纯净单色空间
    "uniform float uBlurRad;",   // GPU 丝滑模糊半径（px，0 马赛克）
    "uniform float uKind;",      // 0=子磁贴未选, 1=主玻璃卡, 2=玻璃选中态, 3=主控激活胶囊

    "float sdRoundBox(float2 p, float2 b, float r) {",
    "  float2 q = abs(p) - b + r;",
    "  return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;",
    "}",

    // 平滑物理水面焦散（轻盈柔和，绝不显厚重凸起）
    "float causticField(float2 p, float t) {",
    "  float a = sin(p.x * 2.0 + t * 0.34 + sin(p.y * 1.8 - t * 0.26));",
    "  float b = cos(p.y * 2.2 - t * 0.28 + sin(p.x * 1.6 + t * 0.22));",
    "  float v = 1.0 - abs(a + b) * 0.5;",
    "  return pow(clamp(v, 0.0, 1.0), 3.8);",
    "}",

    // 13 点双圈高斯圆盘采样（对高清壁纸实时奶油柔焦，彻底杜绝马赛克）
    "float3 sampleSmoothBg(float2 pos, float rad) {",
    "  float3 sum = uBgTex.eval(pos).rgb * 0.20;",
    "  float r1 = rad * 0.52;",
    "  float r2 = rad;",
    "  sum += uBgTex.eval(pos + float2( r1,  0.0)).rgb * 0.08;",
    "  sum += uBgTex.eval(pos + float2(-r1,  0.0)).rgb * 0.08;",
    "  sum += uBgTex.eval(pos + float2( 0.0,  r1)).rgb * 0.08;",
    "  sum += uBgTex.eval(pos + float2( 0.0, -r1)).rgb * 0.08;",
    "  sum += uBgTex.eval(pos + float2( r2 * 0.707,  r2 * 0.707)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2(-r2 * 0.707,  r2 * 0.707)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2( r2 * 0.707, -r2 * 0.707)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2(-r2 * 0.707, -r2 * 0.707)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2( r2,  0.0)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2(-r2,  0.0)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2( 0.0,  r2)).rgb * 0.06;",
    "  sum += uBgTex.eval(pos + float2( 0.0, -r2)).rgb * 0.06;",
    "  return sum;",
    "}",

    "half4 main(float2 fragCoord) {",
    "  float2 halfSz = uRes * 0.5;",
    "  float2 p = fragCoord - halfSz;",
    "  float r = min(uRadius, min(halfSz.x, halfSz.y));",
    "  float d = sdRoundBox(p, halfSz, r);",

    // 零投影、零凸起、零白边：丝滑抗锯齿边缘直接消融
    "  float mask = 1.0 - smoothstep(-1.2, 0.7, d);",
    "  if (mask <= 0.001) return half4(0.0);",

    "  float2 uv = fragCoord / uRes;",
    "  float2 uvAspect = fragCoord / max(uRes.x, uRes.y);",
    "  float drift = 0.06 * sin(uTime * 0.22);",

    // 1) 超薄平面斜向柔光掠过（完全平整现代感）
    "  float sweep = exp(-pow((uv.x * 0.75 + uv.y * 0.55 - 0.36 - drift) / 0.42, 2.0));",
    // 2) 柔和内部体散射
    "  float sss = exp(-length((uv - float2(0.30 + drift, 0.18)) * float2(1.0, 1.35)) * 1.75);",
    // 3) 内部平滑水面焦散光波（离边缘柔滑淡入，不形成边框）
    "  float innerSoft = smoothstep(0.0, -22.0, d);",
    "  float caust = causticField(uvAspect * 2.1, uTime) * (0.30 + 0.70 * innerSoft);",

    "  float3 outCol;",
    "  float outAlpha;",

    "  if (uHasBg > 0.5) {",
    // ===== 模式 A：零泛白纯净光学玻璃（外卡清澈折射，内贴片消除重复叠加，绝不掺白漆） =====
    "    if (uKind < 0.5) {",
    // 未选子贴片：几乎完全隐透，直接透出外层玻璃的鲜活折射壁纸，彻底杜绝泛白
    "      float3 subCol = uDark > 0.5 ? float3(0.0, 0.0, 0.0) : float3(0.05, 0.08, 0.14);",
    "      float subA = (uDark > 0.5 ? 0.08 : 0.04) * mask;",
    "      return half4(subCol * subA, subA);",
    "    }",
    "    if (uKind > 1.5 && uKind < 2.5) {",
    // 选中态子贴片：纯净琉璃聚焦微层次（绝不刷白漆），靠柔和清晰反差 + 圆点凸显选中
    "      float3 selCol = uDark > 0.5 ? float3(1.0, 1.0, 1.0) : float3(0.06, 0.09, 0.16);",
    "      float selA = (uDark > 0.5 ? 0.11 : 0.10) + caust * 0.025;",
    "      selA = clamp(selA, 0.0, 0.20) * mask;",
    "      return half4(selCol * selA, selA);",
    "    }",

    "    float edgeBand = max(r * 0.65, 22.0);",
    "    float edgeT = clamp(1.0 + d / edgeBand, 0.0, 1.0);",
    "    float e = 2.0;",
    "    float2 grad = normalize(float2(",
    "      sdRoundBox(p + float2(e, 0.0), halfSz, r) - sdRoundBox(p - float2(e, 0.0), halfSz, r),",
    "      sdRoundBox(p + float2(0.0, e), halfSz, r) - sdRoundBox(p - float2(0.0, e), halfSz, r)",
    "    ) + 0.0001);",

    "    float2 screenPos = uOffset + fragCoord;",
    "    float bend = pow(edgeT, 2.4) * 16.0;",
    "    float2 refrPos = clamp(screenPos - grad * bend, float2(2.0), max(uScreenRes - float2(2.0), float2(4.0)));",
    "    float blurR = max(uBlurRad, 4.0);",
    "    float3 baseSample = sampleSmoothBg(refrPos, blurR);",

    "    float disp = pow(edgeT, 2.2) * 2.0;",
    "    float rCh = uBgTex.eval(clamp(refrPos - grad * disp, float2(2.0), max(uScreenRes - float2(2.0), float2(4.0)))).r;",
    "    float bCh = uBgTex.eval(clamp(refrPos + grad * disp, float2(2.0), max(uScreenRes - float2(2.0), float2(4.0)))).b;",
    "    float3 refrCol = mix(baseSample, float3(rCh, baseSample.g, bCh), clamp(pow(edgeT, 2.0) * 0.40, 0.0, 0.40));",

    // 仅做极轻微纯净色彩保真调光（0 掺白漆！不发白、不发灰）
    "    if (uDark > 0.5) {",
    "      outCol = refrCol * 0.86 + float3(0.95, 0.98, 1.0) * (sweep * 0.022 + caust * 0.032);",
    "      outAlpha = 0.88;",
    "    } else {",
    "      outCol = refrCol * 1.02 + float3(1.0) * (sweep * 0.025 + caust * 0.035);",
    "      outAlpha = 0.88;",
    "    }",
    "  } else {",
    // ===== 模式 B：纯净单色空间上的超高通透薄玻璃（彻底去灰） =====
    "    if (uDark > 0.5) {",
    "      float3 tint = float3(0.92, 0.95, 1.0);",
    "      float baseA = uKind > 2.5 ? 0.13 : (uKind > 1.5 ? 0.095 : (uKind > 0.5 ? 0.042 : 0.020));",
    "      outCol = tint * (0.42 + 0.26 * sweep + 0.18 * sss) + float3(0.98, 0.99, 1.0) * (caust * 0.14);",
    "      outAlpha = baseA + sweep * 0.025 + sss * 0.018 + caust * 0.030;",
    "    } else {",
    "      float3 tint = float3(0.995, 0.998, 1.0);",
    "      float baseA = uKind > 2.5 ? 0.34 : (uKind > 1.5 ? 0.28 : (uKind > 0.5 ? 0.14 : 0.055));",
    "      outCol = tint * (0.96 + 0.04 * sweep) + float3(1.0) * (caust * 0.14 + sss * 0.05);",
    "      outAlpha = baseA + sweep * 0.035 + sss * 0.025 + caust * 0.045;",
    "    }",
    "  }",

    "  outAlpha = clamp(outAlpha, 0.0, 0.94) * mask;",
    "  outCol = clamp(outCol, 0.0, 1.0);",
    "  return half4(outCol * outAlpha, outAlpha);",
    "}"
].join("\n");

// ---------- 全局共享状态（光学时钟 + 壁纸折射 Shader 纹理） ----------
let lgClock = 0.0;
let liveOpticalDrawables = [];
let lgAnimator = null;
let sharedBgShader = null;
let sharedBgW = LG_DM.widthPixels;
let sharedBgH = LG_DM.heightPixels;
let dummyShader = null;

function initDummyShader() {
    const bmp = LGBitmap.createBitmap(2, 2, LGBitmap.Config.ARGB_8888);
    dummyShader = new LGBitmapShader(bmp, LGShader.TileMode.CLAMP, LGShader.TileMode.CLAMP);
}
initDummyShader();

// 生成高清无马赛克的壁纸折射纹理（保持高清分辨率，模糊由 GPU AGSL 13点高斯圆盘实时完成）
function buildRefractBgShader(srcBmp, screenW, screenH) {
    if (!srcBmp || screenW <= 0 || screenH <= 0) return null;
    try {
        const sw = srcBmp.getWidth();
        const sh = srcBmp.getHeight();
        const scale = Math.max(screenW / sw, screenH / sh);
        const dw = Math.round(sw * scale);
        const dh = Math.round(sh * scale);
        const dx = Math.round((screenW - dw) * 0.5);
        const dy = Math.round((screenH - dh) * 0.5);

        // 直接以原图高清映射到屏幕坐标系（0 下采样马赛克！）
        const shader = new LGBitmapShader(srcBmp, LGShader.TileMode.CLAMP, LGShader.TileMode.CLAMP);
        const sm = new LGMatrix();
        sm.postScale(scale, scale);
        sm.postTranslate(dx, dy);
        shader.setLocalMatrix(sm);
        return shader;
    } catch (e) {
        return null;
    }
}

function makeBackdropDrawable(getDark) {
    if (!HAS_AGSL) {
        return new LGGradient(
            LGGradient.Orientation.TOP_BOTTOM,
            toIntColors(getDark() ? ["#090B10", "#11141C"] : ["#E4E8EF", "#D6DDE8"])
        );
    }
    try {
        const shader = new android.graphics.RuntimeShader(AGSL_BACKDROP);
        const paint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
        const drawable = new LGDrawable({
            draw: function (canvas) {
                const b = this.getBounds();
                const w = b.width();
                const h = b.height();
                if (w <= 0 || h <= 0) return;
                shader.setFloatUniform("uRes", w, h);
                shader.setFloatUniform("uTime", lgClock);
                shader.setFloatUniform("uDark", getDark() ? 1.0 : 0.0);
                paint.setShader(shader);
                canvas.drawRect(0, 0, w, h, paint);
            },
            setAlpha: function () {},
            setColorFilter: function () {},
            getOpacity: function () { return LGPixelFormat.OPAQUE; }
        });
        liveOpticalDrawables.push(drawable);
        return drawable;
    } catch (e) {
        return new LGGradient(
            LGGradient.Orientation.TOP_BOTTOM,
            toIntColors(getDark() ? ["#090B10", "#11141C"] : ["#E4E8EF", "#D6DDE8"])
        );
    }
}

// 绑定到具体 hostView 的物理光学液态玻璃（自动读取 hostView 屏幕位置，滚动时折射画面实时跟手！）
function makeTrueLiquidGlass(hostView, radiusDp, kindVal, getDark, getHasBg) {
    const rPx = dpf(radiusDp || 30);
    if (HAS_AGSL) {
        try {
            const shader = new android.graphics.RuntimeShader(AGSL_TRUE_LIQUID_GLASS);
            const paint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
            const loc = LGArray.newInstance(java.lang.Integer.TYPE, 2);
            const rootLoc = LGArray.newInstance(java.lang.Integer.TYPE, 2);
            const drawable = new LGDrawable({
                draw: function (canvas) {
                    const b = this.getBounds();
                    const w = b.width();
                    const h = b.height();
                    if (w <= 0 || h <= 0) return;

                    let ox = 0.0, oy = 0.0;
                    const useBg = getHasBg() && sharedBgShader != null;
                    if (useBg && hostView) {
                        try {
                            hostView.getLocationInWindow(loc);
                            ui.bg_image.getLocationInWindow(rootLoc);
                            ox = LGArray.getInt(loc, 0) - LGArray.getInt(rootLoc, 0);
                            oy = LGArray.getInt(loc, 1) - LGArray.getInt(rootLoc, 1);
                        } catch (e) {}
                    }

                    shader.setInputShader("uBgTex", useBg ? sharedBgShader : dummyShader);
                    shader.setFloatUniform("uRes", w, h);
                    shader.setFloatUniform("uOffset", ox, oy);
                    shader.setFloatUniform("uScreenRes", sharedBgW, sharedBgH);
                    shader.setFloatUniform("uRadius", rPx);
                    shader.setFloatUniform("uTime", lgClock);
                    shader.setFloatUniform("uDark", getDark() ? 1.0 : 0.0);
                    shader.setFloatUniform("uHasBg", useBg ? 1.0 : 0.0);
                    shader.setFloatUniform("uBlurRad", glassBlurLevel === 0 ? 4.0 : (glassBlurLevel === 1 ? 12.0 : 24.0));
                    shader.setFloatUniform("uKind", kindVal);
                    paint.setShader(shader);
                    canvas.drawRect(0, 0, w, h, paint);
                },
                setAlpha: function () {},
                setColorFilter: function () {},
                getOpacity: function () { return LGPixelFormat.TRANSLUCENT; }
            });
            liveOpticalDrawables.push(drawable);
            return drawable;
        } catch (e) {}
    }
    const d = new LGGradient(
        LGGradient.Orientation.TL_BR,
        toIntColors(getDark() ? ["#1CFFFFFF", "#0CFFFFFF"] : ["#3CFFFFFF", "#1EFFFFFF"])
    );
    d.setCornerRadius(rPx);
    return d;
}

function attachSubtleTouch(view) {
    view.setOnTouchListener(new android.view.View.OnTouchListener({
        onTouch: function (v, event) {
            const act = event.getAction();
            if (act === LGMotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.972).scaleY(0.972).alpha(0.88).setDuration(85).setInterpolator(new LGDecelerate()).start();
            } else if (act === LGMotionEvent.ACTION_UP || act === LGMotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1.0).scaleY(1.0).alpha(1.0).setDuration(150).setInterpolator(new LGDecelerate()).start();
            }
            return false;
        }
    }));
}

function styleMinimalSeekBar(seekbar, dark) {
    try {
        const bgCol = LGColor.parseColor(dark ? "#28FFFFFF" : "#220F172A");
        const fgCol = LGColor.parseColor(dark ? "#D8FFFFFF" : "#CC0F172A");
        const trackH = dpf(4);
        const pBg = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
        const pFg = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
        const rect = new android.graphics.RectF();
        pBg.setColor(bgCol);
        pFg.setColor(fgCol);
        const trackDrawable = new LGDrawable({
            draw: function (canvas) {
                const b = this.getBounds();
                const w = b.width();
                const h = b.height();
                if (w <= 0 || h <= 0) return;
                const cy = h * 0.5;
                const top = cy - trackH * 0.5;
                const bot = cy + trackH * 0.5;
                const r = trackH * 0.5;

                rect.set(0, top, w, bot);
                canvas.drawRoundRect(rect, r, r, pBg);

                const max = Math.max(1, seekbar.getMax());
                const ratio = Math.max(0, Math.min(1, seekbar.getProgress() / max));
                if (ratio > 0.001) {
                    rect.set(0, top, w * ratio, bot);
                    canvas.drawRoundRect(rect, r, r, pFg);
                }
            },
            setAlpha: function () {},
            setColorFilter: function () {},
            getOpacity: function () { return LGPixelFormat.TRANSLUCENT; }
        });
        seekbar.setProgressDrawable(trackDrawable);

        const thumb = new LGGradient();
        thumb.setShape(LGGradient.OVAL);
        thumb.setSize(dp(18), dp(18));
        thumb.setColor(LGColor.parseColor(dark ? "#F8FAFC" : "#0F172A"));
        seekbar.setThumb(thumb);
        seekbar.setSplitTrack(false);
    } catch (e) {}
}

// ---------- 页面布局 ----------
ui.layout(
    <frame id="root_frame" w="*" h="*">
        {/* 自定义壁纸层 */}
        <img id="bg_image" w="*" h="*" scaleType="centerCrop" visibility="gone" />
        <view id="bg_scrim" w="*" h="*" visibility="gone" />

        <vertical id="content_root" w="*" h="*">
            {/* 顶部极简导航（顶部留白会自动叠加上系统状态栏高度） */}
            <horizontal id="top_header" padding="22dp 14dp 16dp 8dp" gravity="center_vertical">
                <vertical layout_weight="1">
                    <text id="hdr_title" text="Voice" textSize="25sp" textStyle="bold" textColor="#F1F5F9" />
                    <text id="hdr_sub" text="ColorOS 免 Root · 四场景语音助理路由" textSize="11sp" textColor="#94A3B8" marginTop="1dp" />
                </vertical>
                <frame id="btn_bg" marginRight="6dp" clickable="true">
                    <text id="btn_bg_t" text="背景" textSize="12sp" textStyle="bold" textColor="#E2E8F0" padding="12dp 7dp" />
                </frame>
                <frame id="btn_theme" marginRight="6dp" clickable="true">
                    <text id="btn_theme_t" text="浅色" textSize="12sp" textStyle="bold" textColor="#E2E8F0" padding="12dp 7dp" />
                </frame>
                <frame id="btn_refresh" clickable="true">
                    <text id="btn_refresh_t" text="刷新" textSize="12sp" textStyle="bold" textColor="#E2E8F0" padding="12dp 7dp" />
                </frame>
            </horizontal>

            <scroll id="main_scroll" w="*" layout_weight="1" overScrollMode="never">
                <vertical padding="16dp 6dp 16dp 38dp">

                    {/* 卡片 1：主状态无框液态玻璃大卡 (32dp 超大圆角) */}
                    <vertical id="card_hero" w="*" padding="22dp 20dp">
                        <horizontal gravity="center_vertical">
                            <view id="status_dot" w="7dp" h="7dp" marginRight="8dp" />
                            <text id="status_label" text="正在连接..." textSize="12sp" textStyle="bold" textColor="#CBD5E1" layout_weight="1" />
                            <text id="status_meta" text="" textSize="11sp" textColor="#94A3B8" />
                        </horizontal>

                        <horizontal w="*" marginTop="14dp">
                            <vertical id="summary_voice" layout_weight="1" marginRight="5dp" padding="14dp 11dp">
                                <text id="sum_v_lbl" text="语音唤醒" textSize="10sp" textColor="#94A3B8" />
                                <text id="sum_v_val" text="--" textSize="14sp" textStyle="bold" textColor="#F8FAFC" marginTop="2dp" />
                                <text id="sum_v_sub" text="锁屏 · --" textSize="10sp" textColor="#94A3B8" marginTop="2dp" />
                            </vertical>
                            <vertical id="summary_power" layout_weight="1" marginLeft="5dp" padding="14dp 11dp">
                                <text id="sum_p_lbl" text="长按电源键" textSize="10sp" textColor="#94A3B8" />
                                <text id="sum_p_val" text="--" textSize="14sp" textStyle="bold" textColor="#F8FAFC" marginTop="2dp" />
                                <text id="sum_p_sub" text="锁屏 · --" textSize="10sp" textColor="#94A3B8" marginTop="2dp" />
                            </vertical>
                        </horizontal>

                        <text id="status_subline" text="默认数字助理：读取中" textSize="11sp" textColor="#94A3B8" marginTop="12dp" />

                        <horizontal w="*" marginTop="15dp" gravity="center_vertical">
                            <frame id="btn_toggle" layout_weight="1" marginRight="8dp" clickable="true">
                                <text id="btn_toggle_t" text="启动转发" textSize="14sp" textStyle="bold" textColor="#F8FAFC" gravity="center" padding="0dp 13dp" />
                            </frame>
                            <frame id="btn_restart" clickable="true">
                                <text id="btn_restart_t" text="重启" textSize="13sp" textStyle="bold" textColor="#F8FAFC" padding="20dp 13dp" />
                            </frame>
                        </horizontal>
                    </vertical>

                    {/* 卡片 2：语音唤醒目标（同心圆角 32dp 外卡 + 20dp 内卡） */}
                    <horizontal margin="8dp 18dp 4dp 8dp" gravity="center_vertical">
                        <text id="sec_voice" text="语音唤醒 · 你好小布" textSize="12sp" textStyle="bold" textColor="#94A3B8" layout_weight="1" />
                        <text id="btn_test_voice" text="测试" textSize="12sp" textStyle="bold" textColor="#F1F5F9" padding="8dp 2dp" clickable="true" />
                    </horizontal>
                    <vertical id="card_voice" w="*" padding="10dp">
                        <horizontal w="*" marginBottom="8dp">
                            <vertical id="v_scene_unlocked" w="0dp" layout_weight="1" marginRight="4dp" padding="12dp 9dp" clickable="true">
                                <text id="v_scene_unlocked_t" text="亮屏解锁后" textSize="12sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="v_scene_unlocked_s" text="--" textSize="10sp" textColor="#94A3B8" marginTop="1dp" />
                            </vertical>
                            <vertical id="v_scene_locked" w="0dp" layout_weight="1" marginLeft="4dp" padding="12dp 9dp" clickable="true">
                                <text id="v_scene_locked_t" text="息屏 · 锁屏时" textSize="12sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="v_scene_locked_s" text="--" textSize="10sp" textColor="#94A3B8" marginTop="1dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*">
                            <vertical id="v_chatgpt_session" layout_weight="1" marginRight="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="v_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="v_chatgpt_session_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="v_chatgpt_session_s" text="锁屏直接开麦" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                            <vertical id="v_gemini_session" layout_weight="1" marginLeft="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="v_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="v_gemini_session_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="v_gemini_session_s" text="锁屏直接开麦" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="8dp">
                            <vertical id="v_chatgpt_voice" w="0dp" layout_weight="1" marginRight="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="v_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="v_chatgpt_voice_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="v_chatgpt_voice_s" text="首轮极高 · xhigh" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                            <vertical id="v_chatgpt_vscreen" w="0dp" layout_weight="1" marginLeft="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="v_chatgpt_vscreen_t" text="ChatGPT 后台" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="v_chatgpt_vscreen_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="v_chatgpt_vscreen_s" text="不切前台 · 同时用别的应用" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <vertical id="v_dot_call" w="*" marginTop="8dp" padding="16dp 12dp" clickable="true">
                            <horizontal gravity="center_vertical">
                                <text id="v_dot_call_t" text="Dot 电话" textSize="13sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="v_dot_call_s" text="后台通话 · 说「挂断电话」结束" textSize="11sp" textColor="#94A3B8" marginLeft="10dp" layout_weight="1" />
                                <view id="v_dot_call_dot" w="6dp" h="6dp" visibility="invisible" />
                            </horizontal>
                        </vertical>
                        <vertical id="v_off" w="*" marginTop="8dp" padding="16dp 12dp" clickable="true">
                            <horizontal gravity="center_vertical">
                                <text id="v_off_t" text="原厂小布" textSize="13sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="v_off_s" text="不拦截，保留小布" textSize="11sp" textColor="#94A3B8" marginLeft="10dp" layout_weight="1" />
                                <view id="v_off_dot" w="6dp" h="6dp" visibility="invisible" />
                            </horizontal>
                        </vertical>
                    </vertical>

                    {/* 卡片 3：长按电源键目标 */}
                    <horizontal margin="8dp 18dp 4dp 8dp" gravity="center_vertical">
                        <text id="sec_power" text="长按电源键 · 0.5 秒" textSize="12sp" textStyle="bold" textColor="#94A3B8" layout_weight="1" />
                        <text id="btn_test_power" text="测试" textSize="12sp" textStyle="bold" textColor="#F1F5F9" padding="8dp 2dp" clickable="true" />
                    </horizontal>
                    <vertical id="card_power" w="*" padding="10dp">
                        <horizontal w="*" marginBottom="8dp">
                            <vertical id="p_scene_unlocked" w="0dp" layout_weight="1" marginRight="4dp" padding="12dp 9dp" clickable="true">
                                <text id="p_scene_unlocked_t" text="亮屏解锁后" textSize="12sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="p_scene_unlocked_s" text="--" textSize="10sp" textColor="#94A3B8" marginTop="1dp" />
                            </vertical>
                            <vertical id="p_scene_locked" w="0dp" layout_weight="1" marginLeft="4dp" padding="12dp 9dp" clickable="true">
                                <text id="p_scene_locked_t" text="息屏 · 锁屏时" textSize="12sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="p_scene_locked_s" text="--" textSize="10sp" textColor="#94A3B8" marginTop="1dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*">
                            <vertical id="p_chatgpt_session" layout_weight="1" marginRight="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="p_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="p_chatgpt_session_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="p_chatgpt_session_s" text="锁屏直接开麦" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                            <vertical id="p_gemini_session" layout_weight="1" marginLeft="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="p_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="p_gemini_session_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="p_gemini_session_s" text="锁屏直接开麦" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="8dp">
                            <vertical id="p_chatgpt_voice" w="0dp" layout_weight="1" marginRight="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="p_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="p_chatgpt_voice_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="p_chatgpt_voice_s" text="首轮极高 · xhigh" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                            <vertical id="p_chatgpt_vscreen" w="0dp" layout_weight="1" marginLeft="5dp" padding="16dp 14dp" clickable="true">
                                <horizontal gravity="center_vertical">
                                    <text id="p_chatgpt_vscreen_t" text="ChatGPT 后台" textSize="14sp" textStyle="bold" textColor="#F8FAFC" layout_weight="1" />
                                    <view id="p_chatgpt_vscreen_dot" w="6dp" h="6dp" visibility="invisible" />
                                </horizontal>
                                <text id="p_chatgpt_vscreen_s" text="不切前台 · 同时用别的应用" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <vertical id="p_dot_call" w="*" marginTop="8dp" padding="16dp 12dp" clickable="true">
                            <horizontal gravity="center_vertical">
                                <text id="p_dot_call_t" text="Dot 电话" textSize="13sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="p_dot_call_s" text="后台通话 · 说「挂断电话」结束" textSize="11sp" textColor="#94A3B8" marginLeft="10dp" layout_weight="1" />
                                <view id="p_dot_call_dot" w="6dp" h="6dp" visibility="invisible" />
                            </horizontal>
                        </vertical>
                        <vertical id="p_off" w="*" marginTop="8dp" padding="16dp 12dp" clickable="true">
                            <horizontal gravity="center_vertical">
                                <text id="p_off_t" text="原厂小布" textSize="13sp" textStyle="bold" textColor="#F8FAFC" />
                                <text id="p_off_s" text="不拦截，保留小布" textSize="11sp" textColor="#94A3B8" marginLeft="10dp" layout_weight="1" />
                                <view id="p_off_dot" w="6dp" h="6dp" visibility="invisible" />
                            </horizontal>
                        </vertical>
                    </vertical>

                    {/* 卡片 4：音频交接微调 */}
                    <text id="sec_tuning" text="麦克风交接延迟" textSize="12sp" textStyle="bold" textColor="#94A3B8" margin="8dp 18dp 0dp 8dp" />
                    <vertical id="card_tuning" w="*" padding="22dp 18dp">
                        <horizontal gravity="center_vertical">
                            <text id="delay_desc" text="掐断小布后等待多久拉起 AI" textSize="12sp" textColor="#94A3B8" layout_weight="1" />
                            <text id="delay_val_text" text="0.25s" textSize="15sp" textStyle="bold" textColor="#F8FAFC" />
                        </horizontal>
                        <seekbar id="sb_delay" w="*" h="28dp" max="10" progress="3" marginTop="10dp" paddingLeft="8dp" paddingRight="8dp" />
                        <horizontal w="*" marginTop="4dp">
                            <text id="lbl_fast" text="0.10s" textSize="10sp" textColor="#94A3B8" layout_weight="1" />
                            <text id="lbl_mid" text="0.25s" textSize="10sp" textColor="#CBD5E1" layout_weight="1" gravity="center" />
                            <text id="lbl_safe" text="0.60s" textSize="10sp" textColor="#94A3B8" layout_weight="1" gravity="end" />
                        </horizontal>
                    </vertical>

                    <text id="sec_xhigh" text="ChatGPT 语音思考强度（全屏 / 后台）" textSize="12sp" textStyle="bold" textColor="#94A3B8" margin="8dp 18dp 0dp 8dp" />
                    <vertical id="card_xhigh" w="*" padding="12dp 14dp">
                        <horizontal w="*">
                            <frame id="xhigh_app_xhigh" w="0dp" layout_weight="1" marginRight="4dp" clickable="true">
                                <text id="xhigh_app_xhigh_t" w="*" text="首轮极高" textSize="12sp" textStyle="bold" gravity="center" padding="0dp 11dp" />
                            </frame>
                            <frame id="xhigh_voice_xhigh" w="0dp" layout_weight="1" marginLeft="2dp" marginRight="2dp" clickable="true">
                                <text id="xhigh_voice_xhigh_t" w="*" text="秒开再切" textSize="12sp" textStyle="bold" gravity="center" padding="0dp 11dp" />
                            </frame>
                            <frame id="xhigh_off" w="0dp" layout_weight="1" marginLeft="4dp" clickable="true">
                                <text id="xhigh_off_t" w="*" text="默认 /voice" textSize="12sp" textStyle="bold" gravity="center" padding="0dp 11dp" />
                            </frame>
                        </horizontal>
                        <text id="xhigh_note" text="全屏和虚拟屏都从空白新聊天进入语音，再核对 6 极高。" textSize="11sp" textColor="#94A3B8" margin="6dp 8dp 6dp 0dp" />
                    </vertical>

                    {/* 运行日志 */}
                    <horizontal margin="8dp 18dp 4dp 8dp" gravity="center_vertical">
                        <text id="sec_log" text="运行日志" textSize="12sp" textStyle="bold" textColor="#94A3B8" layout_weight="1" />
                        <text id="btn_copy_log" text="复制" textSize="12sp" textStyle="bold" textColor="#F1F5F9" padding="8dp 2dp" clickable="true" />
                    </horizontal>
                    <vertical id="card_log" w="*" padding="18dp">
                        <text id="log_view" text="读取中..." textSize="11sp" typeface="monospace" textColor="#CBD5E1" lineSpacingExtra="4dp" />
                    </vertical>

                    <text id="footer_tip" text="右上角「背景」可选壁纸 · 纯手机本地离线运行" textSize="11sp" textColor="#94A3B8" gravity="center" marginTop="18dp" />
                </vertical>
            </scroll>
        </vertical>
    </frame>
);

// ---------- 持久化偏好 ----------
const lgStore = storages.create("true_optical_glass_ui");
let isDarkTheme = lgStore.get("darkMode", true);
let customBgPath = lgStore.get("bgPath", "");
let glassBlurLevel = lgStore.get("glassBlur", 1); // 0=极清透, 1=轻磨砂(推荐), 2=奶油柔焦（底层壁纸永远保持清晰原图）

const getDark = () => isDarkTheme;
const getHasBg = () => !!(customBgPath && files.exists(customBgPath));

function setDotColor(view, hex) {
    const d = new LGGradient();
    d.setShape(LGGradient.OVAL);
    d.setColor(LGColor.parseColor(hex));
    view.setBackground(d);
}

// 绑定真·无边框物理光学液态玻璃（同心圆角：主卡 32dp / 磁贴 20dp / 胶囊 99dp）
ui.root_frame.setBackground(makeBackdropDrawable(getDark));
ui.card_hero.setBackground(makeTrueLiquidGlass(ui.card_hero, 32, 1.0, getDark, getHasBg));
ui.card_voice.setBackground(makeTrueLiquidGlass(ui.card_voice, 32, 1.0, getDark, getHasBg));
ui.card_power.setBackground(makeTrueLiquidGlass(ui.card_power, 32, 1.0, getDark, getHasBg));
ui.card_tuning.setBackground(makeTrueLiquidGlass(ui.card_tuning, 32, 1.0, getDark, getHasBg));
ui.card_xhigh.setBackground(makeTrueLiquidGlass(ui.card_xhigh, 32, 1.0, getDark, getHasBg));
ui.card_log.setBackground(makeTrueLiquidGlass(ui.card_log, 30, 1.0, getDark, getHasBg));

ui.btn_bg.setBackground(makeTrueLiquidGlass(ui.btn_bg, 99, 1.0, getDark, getHasBg));
ui.btn_theme.setBackground(makeTrueLiquidGlass(ui.btn_theme, 99, 1.0, getDark, getHasBg));
ui.btn_refresh.setBackground(makeTrueLiquidGlass(ui.btn_refresh, 99, 1.0, getDark, getHasBg));
ui.summary_voice.setBackground(makeTrueLiquidGlass(ui.summary_voice, 18, 0.0, getDark, getHasBg));
ui.summary_power.setBackground(makeTrueLiquidGlass(ui.summary_power, 18, 0.0, getDark, getHasBg));

// 为 10 个磁贴预先绑定「未选中轻玻璃」与「选中聚焦亮玻璃」两套光学实例（完全玻璃态，无实心黑/白块！）
const tileIds = [
    "v_chatgpt_session", "v_gemini_session", "v_chatgpt_voice", "v_chatgpt_vscreen", "v_dot_call", "v_off",
    "p_chatgpt_session", "p_gemini_session", "p_chatgpt_voice", "p_chatgpt_vscreen", "p_dot_call", "p_off"
];
const sceneTabIds = [
    "v_scene_unlocked", "v_scene_locked",
    "p_scene_unlocked", "p_scene_locked"
];
const tileGlassOff = {};
const tileGlassOn = {};
tileIds.forEach(id => {
    const v = ui[id];
    tileGlassOff[id] = makeTrueLiquidGlass(v, 20, 0.0, getDark, getHasBg);
    tileGlassOn[id] = makeTrueLiquidGlass(v, 20, 2.0, getDark, getHasBg);
});
sceneTabIds.forEach(id => {
    const v = ui[id];
    tileGlassOff[id] = makeTrueLiquidGlass(v, 18, 0.0, getDark, getHasBg);
    tileGlassOn[id] = makeTrueLiquidGlass(v, 18, 2.0, getDark, getHasBg);
    attachSubtleTouch(v);
});
const xhighOptions = {
    app_xhigh: {
        label: "首轮极高",
        subtitle: "首轮极高 · 推荐更快",
        note: "全屏和后台虚拟屏都从新聊天进入语音，保留上次 6 极高无需重切（实测更快更稳）。"
    },
    voice_xhigh: {
        label: "秒开再切",
        subtitle: "直达 /voice 再切档",
        note: "先打开 /voice 再尝试切到 6 极高（ChatGPT 会先重置回 Instant，切档耗时略长）。"
    },
    off: {
        label: "默认 /voice",
        subtitle: "官方默认 /voice",
        note: "全屏直接打开 /voice。后台虚拟屏仍从新聊天进入并核对 6 极高。"
    }
};
Object.keys(xhighOptions).forEach(mode => {
    const id = "xhigh_" + mode;
    const view = ui[id];
    tileGlassOff[id] = makeTrueLiquidGlass(view, 99, 0.0, getDark, getHasBg);
    tileGlassOn[id] = makeTrueLiquidGlass(view, 99, 2.0, getDark, getHasBg);
    attachSubtleTouch(view);
});
const toggleGlassIdle = makeTrueLiquidGlass(ui.btn_toggle, 99, 2.0, getDark, getHasBg);
const hangupGlass = makeTrueLiquidGlass(ui.btn_restart, 99, 3.0, getDark, getHasBg);
const restartGlass = makeTrueLiquidGlass(ui.btn_restart, 99, 1.0, getDark, getHasBg);
ui.btn_restart.setBackground(restartGlass);
const toggleGlassActive = makeTrueLiquidGlass(ui.btn_toggle, 99, 3.0, getDark, getHasBg);

// 滚动时实时重绘所有光学玻璃，让壁纸折射画面跟手流动
try {
    ui.main_scroll.setOnScrollChangeListener(new android.view.View.OnScrollChangeListener({
        onScrollChange: function () {
            if (getHasBg()) invalidateAllOptical();
        }
    }));
} catch (e) {}

function invalidateAllOptical() {
    if (isDestroyed) return;
    for (let i = 0; i < liveOpticalDrawables.length; i++) {
        const d = liveOpticalDrawables[i];
        if (d && d.getCallback && d.getCallback() != null) d.invalidateSelf();
    }
}

// ---------- 自定义壁纸加载 + 折射纹理生成 ----------
const wallpaperRequests = new java.util.concurrent.atomic.AtomicInteger(0);
const wallpaperCacheLock = new java.util.concurrent.locks.ReentrantLock();
let wallpaperCacheRequest = 0;
let wallpaperDecodeId = 0;

function renderWallpaper(bmp, decodeId) {
    if (isDestroyed || decodeId !== wallpaperDecodeId) return;
    sharedBgShader = null;
    ui.bg_image.setVisibility(bmp ? LGView.VISIBLE : LGView.GONE);
    ui.bg_scrim.setVisibility(bmp ? LGView.VISIBLE : LGView.GONE);
    if (!bmp) {
        ui.bg_image.setImageDrawable(null);
        invalidateAllOptical();
        return;
    }
    ui.bg_image.setImageBitmap(bmp);
    sharedBgW = ui.root_frame.getWidth() || LG_DM.widthPixels;
    sharedBgH = ui.root_frame.getHeight() || LG_DM.heightPixels;
    sharedBgShader = buildRefractBgShader(bmp, sharedBgW, sharedBgH);
    applyBgBlurAndScrim();
    ui.root_frame.post(function () {
        if (isDestroyed || decodeId !== wallpaperDecodeId) return;
        const rw = ui.bg_image.getWidth();
        const rh = ui.bg_image.getHeight();
        if (rw > 0 && rh > 0 && (rw !== sharedBgW || rh !== sharedBgH)) {
            sharedBgW = rw;
            sharedBgH = rh;
            sharedBgShader = buildRefractBgShader(bmp, rw, rh);
        }
        invalidateAllOptical();
    });
}

function applyBackgroundImage() {
    const decodeId = ++wallpaperDecodeId;
    if (!getHasBg()) {
        renderWallpaper(null, decodeId);
        return;
    }
    const path = customBgPath;
    threads.start(function () {
        let bmp = null;
        try {
            const opts = new LGBitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            LGBitmapFactory.decodeFile(path, opts);
            const maxDim = Math.max(opts.outWidth, opts.outHeight);
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = maxDim > 2600 ? Math.ceil(maxDim / 2000) : 1;
            bmp = fixExifOrientation(LGBitmapFactory.decodeFile(path, opts), () => new java.io.FileInputStream(path));
        } catch (e) {}
        runUi(() => renderWallpaper(bmp, decodeId));
    });
}

function applyBgBlurAndScrim() {
    if (!getHasBg()) return;
    // 底层背景图始终保持 100% 清晰原图，不做全局模糊（仅在液态玻璃卡片内部做光学折射柔焦）
    try {
        if (LGBuild.VERSION.SDK_INT >= 31) {
            ui.bg_image.setRenderEffect(null);
        }
    } catch (e) {}
    const scrimHex = isDarkTheme ? "#1206080E" : "#08FFFFFF";
    ui.bg_scrim.setBackgroundColor(LGColor.parseColor(scrimHex));
}

function decodePickedImage(resolver, uri, opts) {
    const stream = resolver.openInputStream(uri);
    if (!stream) throw new Error("无法打开图片");
    try {
        return LGBitmapFactory.decodeStream(stream, null, opts);
    } finally {
        stream.close();
    }
}

function fixExifOrientation(bmp, openStream) {
    if (!bmp) return bmp;
    try {
        const Exif = android.media.ExifInterface;
        const stream = openStream();
        let orientation;
        try {
            orientation = new Exif(stream).getAttributeInt(Exif.TAG_ORIENTATION, Exif.ORIENTATION_NORMAL);
        } finally {
            stream.close();
        }
        const matrix = new LGMatrix();
        switch (orientation) {
            case Exif.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
            case Exif.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
            case Exif.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
            case Exif.ORIENTATION_TRANSPOSE: matrix.setRotate(90); matrix.postScale(-1, 1); break;
            case Exif.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
            case Exif.ORIENTATION_TRANSVERSE: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
            case Exif.ORIENTATION_ROTATE_270: matrix.setRotate(-90); break;
            default: return bmp;
        }
        return LGBitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), matrix, true);
    } catch (e) {
        return bmp;
    }
}

ui.emitter.on("activity_result", function (reqCode, resCode, data) {
    if (isDestroyed || reqCode !== REQ_PICK_BG) return;
    if (resCode !== android.app.Activity.RESULT_OK || !data || !data.getData()) return;
    const uri = data.getData();
    const requestId = wallpaperRequests.incrementAndGet();
    const decodeId = ++wallpaperDecodeId;
    threads.start(function () {
        try {
            const resolver = context.getContentResolver();
            const opts = new LGBitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            decodePickedImage(resolver, uri, opts);
            const maxDim = Math.max(opts.outWidth, opts.outHeight);
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = maxDim > 2600 ? Math.ceil(maxDim / 2000) : 1;
            const bmp = fixExifOrientation(decodePickedImage(resolver, uri, opts), () => resolver.openInputStream(uri));
            if (!bmp) throw new Error("图片读取失败，请换一张重试");
            wallpaperCacheLock.lock();
            try {
                if (isDestroyed || requestId !== wallpaperRequests.get()) return;
                const cache = new android.util.AtomicFile(new java.io.File(BG_CACHE_PATH));
                const stream = cache.startWrite();
                let committed = false;
                try {
                    if (!bmp.compress(LGBitmap.CompressFormat.JPEG, 92, stream)) throw new Error("图片编码失败");
                    if (isDestroyed || requestId !== wallpaperRequests.get()) return;
                    cache.finishWrite(stream);
                    committed = true;
                    wallpaperCacheRequest = requestId;
                } finally {
                    if (!committed) cache.failWrite(stream);
                }
            } finally {
                wallpaperCacheLock.unlock();
            }
            runUi(function () {
                if (requestId !== wallpaperRequests.get()) return;
                customBgPath = BG_CACHE_PATH;
                lgStore.put("bgPath", customBgPath);
                renderWallpaper(bmp, decodeId);
                applyTextTheme();
                renderUi();
                toast("已应用自定义折射壁纸");
            });
        } catch (e) {
            runUi(() => { if (requestId === wallpaperRequests.get()) toast("设置壁纸失败：" + e); });
        }
    });
});

function openGalleryPicker() {
    try {
        const intent = new LGIntent(LGIntent.ACTION_PICK);
        intent.setType("image/*");
        activity.startActivityForResult(intent, REQ_PICK_BG);
    } catch (e) {
        try {
            const fallbackIntent = new LGIntent(LGIntent.ACTION_GET_CONTENT);
            fallbackIntent.setType("image/*");
            fallbackIntent.addCategory(LGIntent.CATEGORY_OPENABLE);
            activity.startActivityForResult(fallbackIntent, REQ_PICK_BG);
        } catch (e2) {
            toast("无法打开相册：" + e2);
        }
    }
}

function showBackgroundMenu() {
    const blurNames = ["极清透", "轻磨砂 (推荐)", "奶油柔焦"];
    const items = [
        "从手机相册选择背景图片（原图不模糊）",
        "玻璃卡片折射柔焦：当前「" + blurNames[glassBlurLevel] + "」",
        "恢复默认纯净单色背景"
    ];
    dialogs.select("自定义液态玻璃背景", items).then(idx => {
        if (isDestroyed) return;
        if (idx === 0) {
            openGalleryPicker();
        } else if (idx === 1) {
            glassBlurLevel = (glassBlurLevel + 1) % 3;
            lgStore.put("glassBlur", glassBlurLevel);
            invalidateAllOptical();
            toast("玻璃柔焦已切换：" + blurNames[glassBlurLevel]);
        } else if (idx === 2) {
            const requestId = wallpaperRequests.incrementAndGet();
            customBgPath = "";
            lgStore.put("bgPath", "");
            threads.start(function () {
                wallpaperCacheLock.lock();
                try {
                    if (wallpaperCacheRequest <= requestId) {
                        new android.util.AtomicFile(new java.io.File(BG_CACHE_PATH)).delete();
                    }
                } catch (e) {
                    runUi(() => { if (requestId === wallpaperRequests.get()) toast("清理旧壁纸缓存失败：" + e); });
                } finally {
                    wallpaperCacheLock.unlock();
                }
            });
            applyBackgroundImage();
            applyTextTheme();
            renderUi();
            toast("已恢复纯净单色背景");
        }
    });
}

// ---------- 光学焦散微呼吸时钟 ----------
function startOpticalClock() {
    if (isDestroyed || !HAS_AGSL) return;
    stopOpticalClock();
    try {
        lgAnimator = LGValueAnimator.ofFloat(0.0, 628.3185);
        lgAnimator.setDuration(200000);
        lgAnimator.setRepeatCount(LGValueAnimator.INFINITE);
        lgAnimator.setInterpolator(new LGLinearInterp());
        let lastFrame = 0;
        lgAnimator.addUpdateListener(new LGValueAnimator.AnimatorUpdateListener({
            onAnimationUpdate: function (anim) {
                const now = java.lang.System.currentTimeMillis();
                if (now - lastFrame < 33) return;
                lastFrame = now;
                lgClock = anim.getAnimatedValue();
                invalidateAllOptical();
            }
        }));
        lgAnimator.start();
    } catch (e) {}
}

function stopOpticalClock() {
    try {
        if (lgAnimator) {
            lgAnimator.cancel();
            lgAnimator = null;
        }
    } catch (e) {}
}

ui.emitter.on("pause", stopOpticalClock);
ui.emitter.on("resume", startOpticalClock);
function onDestroyed() {
    isDestroyed = true;
    wallpaperRequests.incrementAndGet();
    stopOpticalClock();
}
ui.emitter.on("destroy", onDestroyed);
events.on("exit", onDestroyed);

// 彻底接管 AutoJs6 父容器 fitsSystemWindows，让壁纸与单色背景真正铺满到 y=0 最顶端（零白条/零黑条）
function setupEdgeToEdge() {
    try {
        const win = activity.getWindow();
        if (LGBuild.VERSION.SDK_INT >= 30) {
            win.setDecorFitsSystemWindows(false);
        }
        win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        win.setStatusBarColor(LGColor.TRANSPARENT);
        win.setNavigationBarColor(LGColor.TRANSPARENT);
        if (LGBuild.VERSION.SDK_INT >= 29) {
            win.setStatusBarContrastEnforced(false);
            win.setNavigationBarContrastEnforced(false);
        }
    } catch (e) {}

    // 递归清掉 AutoJs6 外层包装容器的 fitsSystemWindows 与 paddingTop，避免露出底层纯白条
    try {
        let p = ui.root_frame.getParent();
        for (let i = 0; i < 6 && p != null; i++) {
            if (p instanceof android.view.View) {
                p.setFitsSystemWindows(false);
                if (p.getPaddingTop() > 0) {
                    p.setPadding(p.getPaddingLeft(), 0, p.getPaddingRight(), p.getPaddingBottom());
                }
            }
            p = p.getParent();
        }
    } catch (e) {}

    let sbH = dp(36);
    try {
        const res = context.getResources();
        const id = res.getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) sbH = res.getDimensionPixelSize(id);
    } catch (e) {}
    try {
        ui.top_header.setPadding(dp(22), sbH + dp(12), dp(16), dp(8));
    } catch (e) {}
}

function clearDecorStatusBarOverlay() {
    try {
        const decor = activity.getWindow().getDecorView();
        if (decor instanceof android.view.ViewGroup) {
            for (let i = 0; i < decor.getChildCount(); i++) {
                const child = decor.getChildAt(i);
                const cid = child.getId();
                if (cid === android.R.id.statusBarBackground || cid === android.R.id.navigationBarBackground) {
                    child.setBackgroundColor(LGColor.TRANSPARENT);
                    child.setVisibility(LGView.GONE);
                }
            }
        }
    } catch (e) {}
}

function applySystemBarIcons(dark) {
    try {
        const win = activity.getWindow();
        win.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
            LGColor.parseColor(dark ? "#0A0C10" : "#E5E9F0")
        ));
        win.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        win.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        win.setStatusBarColor(LGColor.TRANSPARENT);
        win.setNavigationBarColor(LGColor.TRANSPARENT);
        if (LGBuild.VERSION.SDK_INT >= 29) {
            win.setStatusBarContrastEnforced(false);
            win.setNavigationBarContrastEnforced(false);
        }
        clearDecorStatusBarOverlay();
        if (LGBuild.VERSION.SDK_INT >= 30) {
            const ctrl = win.getInsetsController();
            if (ctrl) {
                const mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ctrl.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        } else {
            const decor = win.getDecorView();
            let vis = decor.getSystemUiVisibility();
            vis = dark ? (vis & ~LGView.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (vis | LGView.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            decor.setSystemUiVisibility(vis);
        }
    } catch (e) {}
}

postUi(function () {
    setupEdgeToEdge();
    applySystemBarIcons(isDarkTheme);
}, 50);
postUi(function () {
    clearDecorStatusBarOverlay();
    applySystemBarIcons(isDarkTheme);
}, 300);

function applyTextTheme() {
    const dark = isDarkTheme;
    const hasBg = getHasBg();

    applySystemBarIcons(dark);
    postUi(function () { applySystemBarIcons(isDarkTheme); }, 60);

    const tPrimary = LGColor.parseColor(dark ? "#F8FAFC" : "#0F172A");
    const tSecond = LGColor.parseColor(dark ? (hasBg ? "#E2E8F0" : "#CBD5E1") : "#334155");
    const tMuted = LGColor.parseColor(dark ? (hasBg ? "#CBD5E1" : "#94A3B8") : "#475569");
    const tLog = LGColor.parseColor(dark ? "#E2E8F0" : "#1E293B");

    ui.btn_bg_t.setTextColor(tSecond);
    ui.btn_theme_t.setText(dark ? "浅色" : "深色");
    ui.btn_theme_t.setTextColor(tSecond);
    ui.btn_refresh_t.setTextColor(tSecond);
    ui.hdr_title.setTextColor(tPrimary);
    ui.hdr_sub.setTextColor(tMuted);
    ui.status_label.setTextColor(tSecond);
    ui.status_meta.setTextColor(tMuted);
    ui.sum_v_lbl.setTextColor(tMuted);
    ui.sum_p_lbl.setTextColor(tMuted);
    ui.sum_v_val.setTextColor(tPrimary);
    ui.sum_p_val.setTextColor(tPrimary);
    ui.sum_v_sub.setTextColor(tMuted);
    ui.sum_p_sub.setTextColor(tMuted);
    ui.status_subline.setTextColor(tMuted);
    ui.btn_restart_t.setTextColor(tPrimary);

    ui.sec_voice.setTextColor(tSecond);
    ui.sec_power.setTextColor(tSecond);
    ui.sec_tuning.setTextColor(tSecond);
    ui.sec_xhigh.setTextColor(tSecond);
    ui.sec_log.setTextColor(tSecond);
    ui.btn_test_voice.setTextColor(tPrimary);
    ui.btn_test_power.setTextColor(tPrimary);
    ui.btn_copy_log.setTextColor(tPrimary);

    ui.delay_desc.setTextColor(tMuted);
    ui.xhigh_note.setTextColor(tMuted);
    ui.delay_val_text.setTextColor(tPrimary);
    ui.lbl_fast.setTextColor(tMuted);
    ui.lbl_mid.setTextColor(tSecond);
    ui.lbl_safe.setTextColor(tMuted);
    ui.log_view.setTextColor(tLog);
    ui.footer_tip.setTextColor(tMuted);

    styleMinimalSeekBar(ui.sb_delay, dark);
    applyBgBlurAndScrim();
    invalidateAllOptical();
}

[
    ui.btn_bg, ui.btn_theme, ui.btn_refresh, ui.btn_toggle, ui.btn_restart,
    ui.btn_test_voice, ui.btn_test_power, ui.btn_copy_log,
    ui.v_chatgpt_session, ui.v_gemini_session, ui.v_chatgpt_voice, ui.v_chatgpt_vscreen, ui.v_dot_call, ui.v_off,
    ui.p_chatgpt_session, ui.p_gemini_session, ui.p_chatgpt_voice, ui.p_chatgpt_vscreen, ui.p_dot_call, ui.p_off
].forEach(attachSubtleTouch);

applyBackgroundImage();
applyTextTheme();
startOpticalClock();

// ---------- 状态与 Shizuku ----------
let state = {
    running: false,
    pid: "",
    voiceUnlocked: "chatgpt_voice",
    voiceLocked: "chatgpt_session",
    powerUnlocked: "chatgpt_voice",
    powerLocked: "chatgpt_session",
    delay: "0.25",
    xhighMode: "app_xhigh",
    vdisplayActive: false,
    vdisplayStarting: false,
    vdisplayStopping: false,
    vdisplayReason: "",
    wakeupUid: "",
    role: "",
    logs: "",
    shizukuOk: true,
    errorMsg: ""
};
let voiceScene = "unlocked";
let powerScene = "unlocked";
let isSyncingUi = false;
let isBusy = false;
let pendingDelay = null;
let trackingDelay = false;

function runShizuku(cmd) {
    try {
        let res;
        if (typeof shizuku === "function") res = shizuku(cmd);
        else if (typeof shizuku === "object" && shizuku && typeof shizuku.execCommand === "function") res = shizuku.execCommand(cmd);
        if (!res || res.code !== 0) {
            const detail = res && (res.error || res.result);
            return { ok: false, out: detail ? String(detail).trim() : ("未获得成功退出码（" + (res ? res.code : "无结果") + "）") };
        }
        return { ok: true, out: String(res.result || "") };
    } catch (e) {
        return { ok: false, out: "Shizuku 执行失败：" + e };
    }
}

function progressToDelay(p) {
    return (0.10 + p * 0.05).toFixed(2);
}

function delayToProgress(delayStr) {
    const v = parseFloat(delayStr);
    if (isNaN(v)) return 3;
    return Math.max(0, Math.min(10, Math.round((v - 0.10) / 0.05)));
}

function shortLabel(target) {
    if (target === "dot_call") return "Dot 电话";
    if (target === "chatgpt_session") return "ChatGPT 浮层";
    if (target === "gemini_session" || target === "gemini") return "Gemini 浮层";
    if (target === "chatgpt_voice") return "ChatGPT 全屏";
    if (target === "chatgpt_vscreen") return "GPT 后台";
    return "原厂小布";
}

function fullLabel(target, scene) {
    if (target === "chatgpt_vscreen") return scene === "locked" ? "ChatGPT 锁屏极高" : "ChatGPT 后台";
    return shortLabel(target);
}

function paintTile(id, selected) {
    const dark = isDarkTheme;
    const hasBg = getHasBg();
    const box = ui[id];
    const titleView = ui[id + "_t"];
    const subView = ui[id + "_s"];
    const dotView = ui[id + "_dot"];

    // 统一全玻璃态：选中态为更聚焦通透的亮玻璃 + 精致 6dp 指示微光点，绝不用实心黑/白块破坏质感
    if (selected) {
        box.setBackground(tileGlassOn[id]);
        titleView.setTextColor(LGColor.parseColor(dark ? "#FFFFFF" : "#0B1324"));
        subView.setTextColor(LGColor.parseColor(dark ? "#E2E8F0" : "#334155"));
        setDotColor(dotView, dark ? "#34D399" : "#0F172A");
        dotView.setVisibility(LGView.VISIBLE);
    } else {
        box.setBackground(tileGlassOff[id]);
        titleView.setTextColor(LGColor.parseColor(dark ? (hasBg ? "#D8E2EE" : "#CBD5E1") : "#334155"));
        subView.setTextColor(LGColor.parseColor(dark ? (hasBg ? "#A3B4C8" : "#64748B") : "#64748B"));
        dotView.setVisibility(LGView.INVISIBLE);
    }
}

function paintSceneTab(id, selected, targetName) {
    const dark = isDarkTheme;
    const hasBg = getHasBg();
    ui[id].setBackground(selected ? tileGlassOn[id] : tileGlassOff[id]);
    ui[id + "_t"].setTextColor(LGColor.parseColor(selected
        ? (dark ? "#FFFFFF" : "#0B1324")
        : (dark ? (hasBg ? "#CBD5E1" : "#94A3B8") : "#475569")));
    ui[id + "_s"].setText(shortLabel(targetName));
    ui[id + "_s"].setTextColor(LGColor.parseColor(selected
        ? (dark ? "#E2E8F0" : "#334155")
        : (dark ? (hasBg ? "#94A3B8" : "#64748B") : "#64748B")));
}

function getEntrySceneTarget(entry, scene) {
    if (entry === "voice") return scene === "locked" ? state.voiceLocked : state.voiceUnlocked;
    return scene === "locked" ? state.powerLocked : state.powerUnlocked;
}

function layoutChatGptRow(prefix, scene, xhighSubtitle) {
    const locked = scene === "locked";
    const voiceTile = ui[prefix + "_chatgpt_voice"];
    const bgTile = ui[prefix + "_chatgpt_vscreen"];
    voiceTile.setVisibility(locked ? LGView.GONE : LGView.VISIBLE);
    ui[prefix + "_chatgpt_voice_s"].setText(xhighSubtitle);
    ui[prefix + "_chatgpt_vscreen_t"].setText(locked ? "ChatGPT 锁屏极高" : "ChatGPT 后台");
    ui[prefix + "_chatgpt_vscreen_s"].setText(locked ? "免解锁纯语音 · 再触发挂断" : "不切前台 · 同时用别的应用");
    try {
        const lp = bgTile.getLayoutParams();
        if (lp && lp.leftMargin !== undefined) {
            lp.leftMargin = locked ? 0 : dp(5);
            bgTile.setLayoutParams(lp);
        }
    } catch (e) {}
}

function renderUi() {
    isSyncingUi = true;
    const dark = isDarkTheme;
    try {
        const curXhigh = xhighOptions[state.xhighMode] || xhighOptions.app_xhigh;
        const xhighSub = curXhigh.subtitle;
        ui.xhigh_note.setText(curXhigh.note);
        const canHangup = state.shizukuOk && (state.vdisplayActive || state.vdisplayStarting);
        const hangingUp = state.shizukuOk && state.vdisplayStopping;
        ui.btn_restart.setEnabled(!hangingUp);
        ui.btn_restart.setBackground(canHangup || hangingUp ? hangupGlass : restartGlass);
        const effortPending = state.vdisplayStarting && state.vdisplayReason === "EFFORT_XHIGH_UNCONFIRMED";
        ui.btn_restart_t.setText(hangingUp ? "正在挂断..." : (canHangup ? (state.vdisplayActive || effortPending ? "挂断语音" : "取消启动") : "重启"));
        ui.btn_restart_t.setTextColor(LGColor.parseColor(canHangup && dark ? "#FFFFFF"
            : (dark ? "#F8FAFC" : "#0F172A")));

        ui.btn_test_voice.setText(voiceScene === "locked" ? "测试锁屏" : "测试解锁");
        ui.btn_test_power.setText(powerScene === "locked" ? "测试锁屏" : "测试解锁");

        ui.v_chatgpt_session_s.setText(voiceScene === "locked" ? "免解锁浮层 · 即时" : "轻快浮层 · 默认即时");
        ui.v_gemini_session_s.setText(voiceScene === "locked" ? "免解锁浮层 · 直答" : "轻快浮层 · 即问即答");
        layoutChatGptRow("v", voiceScene, xhighSub);

        ui.p_chatgpt_session_s.setText(powerScene === "locked" ? "免解锁浮层 · 即时" : "轻快浮层 · 默认即时");
        ui.p_gemini_session_s.setText(powerScene === "locked" ? "免解锁浮层 · 直答" : "轻快浮层 · 即问即答");
        layoutChatGptRow("p", powerScene, xhighSub);
        Object.keys(xhighOptions).forEach(mode => {
            const id = "xhigh_" + mode;
            const selected = mode === state.xhighMode;
            ui[id].setSelected(selected);
            ui[id].setBackground(selected ? tileGlassOn[id] : tileGlassOff[id]);
            ui[id + "_t"].setTextColor(LGColor.parseColor(selected
                ? (dark ? "#FFFFFF" : "#0B1324")
                : (dark ? (getHasBg() ? "#D8E2EE" : "#CBD5E1") : "#334155")));
        });
        if (!state.shizukuOk) {
            setDotColor(ui.status_dot, "#EF4444");
            ui.status_label.setText("Shizuku 未连接");
            ui.status_meta.setText("");
            ui.sum_v_val.setText("--");
            ui.sum_p_val.setText("--");
            ui.sum_v_sub.setText("锁屏 · --");
            ui.sum_p_sub.setText("锁屏 · --");
            ui.status_subline.setText("重启后点下方按钮自动唤醒 Shizuku 并启动热引擎");
            ui.btn_toggle.setBackground(toggleGlassActive);
            ui.btn_toggle_t.setTextColor(LGColor.parseColor(dark ? "#FFFFFF" : "#0B1324"));
            ui.btn_toggle_t.setText("唤醒 Shizuku 并启动");
            ui.log_view.setText(state.errorMsg || "连接失败");
            return;
        }

        if (state.running) {
            setDotColor(ui.status_dot, "#10B981");
            ui.status_label.setText("运行中");
            ui.status_meta.setText("PID " + state.pid);
            ui.btn_toggle.setBackground(toggleGlassIdle);
            ui.btn_toggle_t.setTextColor(LGColor.parseColor(dark ? "#F8FAFC" : "#0F172A"));
            ui.btn_toggle_t.setText("停止助理转发");
        } else {
            setDotColor(ui.status_dot, "#94A3B8");
            ui.status_label.setText("已停止");
            ui.status_meta.setText("转发已关闭");
            ui.btn_toggle.setBackground(toggleGlassActive);
            ui.btn_toggle_t.setTextColor(LGColor.parseColor(dark ? "#FFFFFF" : "#0B1324"));
            ui.btn_toggle_t.setText("启动四场景助理转发");
        }

        ui.sum_v_val.setText(state.voiceUnlocked === state.voiceLocked
            ? shortLabel(state.voiceUnlocked)
            : ("解锁 · " + shortLabel(state.voiceUnlocked)));
        ui.sum_v_sub.setText(state.voiceUnlocked === state.voiceLocked
            ? "锁屏与解锁统一"
            : ("锁屏 · " + shortLabel(state.voiceLocked)));
        ui.sum_p_val.setText(state.powerUnlocked === state.powerLocked
            ? shortLabel(state.powerUnlocked)
            : ("解锁 · " + shortLabel(state.powerUnlocked)));
        ui.sum_p_sub.setText(state.powerUnlocked === state.powerLocked
            ? "锁屏与解锁统一"
            : ("锁屏 · " + shortLabel(state.powerLocked)));

        const roleName = state.role.indexOf("chatgpt") >= 0
            ? "ChatGPT"
            : (state.role.indexOf("googlequicksearchbox") >= 0 ? "Google / Gemini" : (state.role || "未读取"));
        let statusDetail = "默认助理：" + roleName;
        if (state.vdisplayActive) statusDetail = "虚拟屏语音通话中，可再次触发或点挂断";
        else if (state.vdisplayStarting) statusDetail = "虚拟屏正在启动";
        else if (state.vdisplayStopping) statusDetail = "正在结束虚拟屏语音";
        if (state.vdisplayReason === "HANGUP_UNCONFIRMED") statusDetail = "未确认虚拟屏语音已挂断";
        else if (state.vdisplayActive && state.vdisplayReason === "DOT_LISTENING") statusDetail = "Dot 通话中 · 说「挂断电话」即可结束";
        else if (state.vdisplayActive && state.vdisplayReason === "DOT_MANUAL_ONLY") statusDetail = "Dot 通话中 · 离线识别不可用，请点挂断";
        else if (state.vdisplayActive && state.vdisplayReason === "DOT_CALL_STARTED") statusDetail = "Dot 正在连接 · 可点挂断";
        else if (state.vdisplayActive && state.vdisplayReason === "DOT_WAITING_MIC") statusDetail = "Dot 仍未开麦 · 继续等待或点挂断";
        else if (!state.vdisplayActive && state.vdisplayReason === "DOT_VOICE_HANGUP") statusDetail = "已通过口令挂断 Dot 电话";
        else if (effortPending) statusDetail = "已进入语音界面 · 极高档位未确认";
        else if (!state.vdisplayActive && state.vdisplayReason === "DOT_SESSION_REPLACED") statusDetail = "Dot 通话已切换 · 本次监听已退出";
        else if (state.vdisplayReason === "HANDOFF_TO_MAIN_DISPLAY") statusDetail = "语音已转到主屏 · " + statusDetail;
        ui.status_subline.setText(statusDetail);

        paintSceneTab("v_scene_unlocked", voiceScene === "unlocked", state.voiceUnlocked);
        paintSceneTab("v_scene_locked", voiceScene === "locked", state.voiceLocked);
        paintSceneTab("p_scene_unlocked", powerScene === "unlocked", state.powerUnlocked);
        paintSceneTab("p_scene_locked", powerScene === "locked", state.powerLocked);

        const activeVoiceTarget = getEntrySceneTarget("voice", voiceScene);
        paintTile("v_chatgpt_session", activeVoiceTarget === "chatgpt_session");
        paintTile("v_gemini_session", activeVoiceTarget === "gemini_session");
        paintTile("v_chatgpt_voice", activeVoiceTarget === "chatgpt_voice");
        paintTile("v_chatgpt_vscreen", activeVoiceTarget === "chatgpt_vscreen");
        paintTile("v_dot_call", activeVoiceTarget === "dot_call");
        paintTile("v_off", activeVoiceTarget === "off");

        const activePowerTarget = getEntrySceneTarget("power", powerScene);
        paintTile("p_chatgpt_session", activePowerTarget === "chatgpt_session");
        paintTile("p_gemini_session", activePowerTarget === "gemini_session");
        paintTile("p_chatgpt_voice", activePowerTarget === "chatgpt_voice");
        paintTile("p_chatgpt_vscreen", activePowerTarget === "chatgpt_vscreen");
        paintTile("p_dot_call", activePowerTarget === "dot_call");
        paintTile("p_off", activePowerTarget === "off");

        if (!trackingDelay && pendingDelay === null) {
            ui.delay_val_text.setText(state.delay + "s");
            ui.sb_delay.setProgress(delayToProgress(state.delay));
        }
        ui.log_view.setText(state.logs && state.logs.trim() ? state.logs.trim() : "暂无记录");
    } finally {
        isSyncingUi = false;
    }
}

function readStatus(out) {
    const separator = out.match(/^--- RECENT LOG ---\r?$/m);
    const headerPart = separator ? out.slice(0, separator.index) : out;
    const status = headerPart.match(/^STATUS=(RUNNING|STOPPED)(?:[ \t]+([^\r\n]*))?$/m);
    if (!status) return false;
    const fields = status[2] || "";
    const routes = (headerPart.match(/^ROUTES[ \t]+([^\r\n]*)$/m) || [])[1] || "";
    const readTarget = (line, key) => {
        const match = line.match(new RegExp("(?:^| )" + key + "=(chatgpt_session|gemini_session|chatgpt_voice|chatgpt_vscreen|dot_call|off)(?: |$)"));
        return match ? match[1] : "";
    };
    const fallbackVoice = readTarget(fields, "voice") || "chatgpt_voice";
    const fallbackPower = readTarget(fields, "power") || "chatgpt_voice";
    const voiceMode = headerPart.match(/^VOICE_XHIGH_MODE=(app_xhigh|voice_xhigh|off)[ \t]*\r?$/m);
    const vdisplay = headerPart.match(/^VDISPLAY=(ACTIVE|STARTING|STOPPING|IDLE)(?:[ \t]+[^\r\n]*)?\r?$/m);
    state.running = status[1] === "RUNNING";
    state.pid = (fields.match(/(?:^| )pid=(\d+)/) || [])[1] || "";
    state.voiceUnlocked = readTarget(routes, "voice_unlocked") || fallbackVoice;
    state.voiceLocked = readTarget(routes, "voice_locked") || (fallbackVoice === "chatgpt_voice" ? "chatgpt_session" : fallbackVoice);
    state.powerUnlocked = readTarget(routes, "power_unlocked") || fallbackPower;
    state.powerLocked = readTarget(routes, "power_locked") || (fallbackPower === "chatgpt_voice" ? "chatgpt_session" : fallbackPower);
    state.delay = (fields.match(/(?:^| )delay=([0-9.]+)s/) || [])[1] || "0.25";
    state.xhighMode = voiceMode ? voiceMode[1] : "app_xhigh";
    state.vdisplayActive = !!vdisplay && vdisplay[1] === "ACTIVE";
    state.vdisplayStarting = !!vdisplay && vdisplay[1] === "STARTING";
    state.vdisplayStopping = !!vdisplay && vdisplay[1] === "STOPPING";
    state.vdisplayReason = (headerPart.match(/^VDISPLAY_REASON=([^\r\n]*)\r?$/m) || [])[1] || "";
    state.wakeupUid = (headerPart.match(/^WAKEUP_UID=(\d+)\r?$/m) || [])[1] || "";
    state.role = (headerPart.match(/^ASSISTANT_ROLE=([^\r\n]*)$/m) || [])[1] || "";
    state.logs = separator ? out.slice(separator.index + separator[0].length).trim() : "";
    return true;
}

function fetchStatusAsync(hintToast) {
    if (!isBusy && !isDestroyed) runActionAsync(null, hintToast, null);
}

function runActionAsync(shellCmd, okToast, expectedOutput) {
    if (isDestroyed) return false;
    if (isBusy) {
        toast("请稍候...");
        return false;
    }
    isBusy = true;
    let started = false;
    try {
        threads.start(function () {
            let scheduled = false;
            try {
                const action = shellCmd ? runShizuku(shellCmd) : null;
                const status = runShizuku("sh " + LG_SCRIPT + " status");
                if (!isDestroyed) {
                    scheduled = true;
                    runUi(function () {
                        try {
                            const success = !action || (action.ok && expectedOutput.test(action.out));
                            state.shizukuOk = status.ok && readStatus(status.out);
                            state.errorMsg = state.shizukuOk ? "" : (status.out || "未找到脚本 " + LG_SCRIPT);
                            renderUi();
                            if (!success) toast("执行失败：" + (action.out || "未收到预期回执"));
                            else if (okToast && (action || state.shizukuOk)) toast(okToast);
                        } finally {
                            isBusy = false;
                            flushPendingDelay();
                        }
                    });
                }
            } finally {
                if (!scheduled) {
                    isBusy = false;
                    postUi(flushPendingDelay, 0);
                }
            }
        });
        started = true;
    } catch (e) {
        if (!isDestroyed) toast("无法启动后台操作：" + e);
    } finally {
        if (!started) isBusy = false;
    }
    return started;
}

function flushPendingDelay() {
    if (isBusy || isDestroyed || pendingDelay === null) return;
    const d = pendingDelay;
    pendingDelay = null;
    runActionAsync("sh " + LG_SCRIPT + " set-delay " + d, "延迟 " + d + "s",
        new RegExp("^CONFIG_SAVED: [^\\r\\n]* delay=" + d.replace(".", "\\.") + "\\r?$", "m"));
}
// ---------- 事件绑定 ----------
ui.btn_bg.click(() => showBackgroundMenu());

ui.btn_theme.click(() => {
    isDarkTheme = !isDarkTheme;
    lgStore.put("darkMode", isDarkTheme);
    applyTextTheme();
    renderUi();
});

ui.btn_refresh.click(() => fetchStatusAsync("已刷新"));

function wakeShizukuAndStartAsync() {
    if (isDestroyed) return false;
    if (isBusy) {
        toast("请稍候...");
        return false;
    }
    isBusy = true;
    toast("正在唤醒 Shizuku 并启动热引擎...");
    let started = false;
    try {
        threads.start(function () {
            let scheduled = false;
            try {
                try {
                    const wakeIntent = new LGIntent(SHIZUKU_START_ACTION);
                    wakeIntent.setPackage(SHIZUKU_PKG);
                    context.sendBroadcast(wakeIntent);
                } catch (e) {}
                let ready = false;
                let status = { ok: false, out: "" };
                const deadline = Date.now() + 15000;
                while (!isDestroyed && Date.now() < deadline) {
                    status = runShizuku("sh " + LG_SCRIPT + " status");
                    if (status.ok && /^STATUS=(?:RUNNING|STOPPED)\b/m.test(status.out)) {
                        ready = true;
                        break;
                    }
                    sleep(1200);
                }
                let action = null;
                if (ready && !/^STATUS=RUNNING\b/m.test(status.out)) {
                    action = runShizuku("sh " + LG_SCRIPT + " start");
                    status = runShizuku("sh " + LG_SCRIPT + " status");
                }
                if (!isDestroyed) {
                    scheduled = true;
                    runUi(function () {
                        try {
                            state.shizukuOk = status.ok && readStatus(status.out);
                            state.errorMsg = state.shizukuOk ? "" : (status.out || "未连上 Shizuku，请检查无线调试或手动打开 Shizuku");
                            renderUi();
                            if (!state.shizukuOk) {
                                toast("自动唤醒超时，正在为你打开 Shizuku...");
                                try { app.launchPackage(SHIZUKU_PKG); } catch (e) {}
                            } else if (action && (!action.ok || !/^STARTED \(pid=\d+,/m.test(action.out))) {
                                toast("Shizuku 已连接，但启动失败：" + (action.out || ""));
                            } else {
                                toast(state.running ? "Shizuku 与热引擎已就绪" : "Shizuku 已连接");
                            }
                        } finally {
                            isBusy = false;
                            flushPendingDelay();
                        }
                    });
                }
            } finally {
                if (!scheduled) {
                    isBusy = false;
                    postUi(flushPendingDelay, 0);
                }
            }
        });
        started = true;
    } catch (e) {
        if (!isDestroyed) toast("无法启动唤醒流程：" + e);
    } finally {
        if (!started) isBusy = false;
    }
    return started;
}

ui.btn_toggle.click(() => {
    if (!state.shizukuOk) {
        wakeShizukuAndStartAsync();
        return;
    }
    if (state.running) {
        runActionAsync("sh " + LG_SCRIPT + " stop", "已停止", /^(?:STOPPED \(pid=\d+\)|NOT_RUNNING)\r?$/m);
    } else {
        runActionAsync("sh " + LG_SCRIPT + " start", "已启动", /^STARTED \(pid=\d+, [^\r\n]+\)\r?$/m);
    }
});

ui.btn_restart.click(() => {
    if (isBusy || state.vdisplayStopping) return;
    if (state.shizukuOk && (state.vdisplayActive || state.vdisplayStarting)) {
        state.vdisplayStopping = true;
        renderUi();
        if (!runActionAsync("sh " + LG_SCRIPT + " stop-vdisplay", "虚拟屏已结束", /^VDISPLAY_(?:STOPPED|IDLE)\r?$/m)) {
            state.vdisplayStopping = false;
            renderUi();
        }
    } else {
        runActionAsync("sh " + LG_SCRIPT + " restart", "已重启", /^STARTED \(pid=\d+, [^\r\n]+\)\r?$/m);
    }
});

function sceneTitle(scene) {
    return scene === "locked" ? "锁屏时" : "解锁后";
}

function setRouteTarget(entry, scene, target) {
    const entryName = entry === "voice" ? "语音" : "电源键";
    runActionAsync(
        "sh " + LG_SCRIPT + " set-route " + entry + " " + scene + " " + target,
        entryName + "·" + sceneTitle(scene) + " → " + fullLabel(target, scene),
        new RegExp("^CONFIG_SAVED: route=" + entry + "_" + scene + "=" + target + "\\r?$", "m")
    );
}

ui.v_scene_unlocked.click(() => { voiceScene = "unlocked"; renderUi(); });
ui.v_scene_locked.click(() => { voiceScene = "locked"; renderUi(); });
ui.p_scene_unlocked.click(() => { powerScene = "unlocked"; renderUi(); });
ui.p_scene_locked.click(() => { powerScene = "locked"; renderUi(); });

function testRoute(entry, scene, label) {
    const target = getEntrySceneTarget(entry, scene);
    if (target === "off") {
        toast(label + "·" + sceneTitle(scene) + " 当前为原厂小布");
        return;
    }
    runActionAsync("sh " + LG_SCRIPT + " test " + entry + " " + scene,
        "已触发" + label + "测试 · " + fullLabel(target, scene),
        testReceipt(target));
}

function testReceipt(target) {
    return new RegExp("^TEST_DONE \\(target=" + target + "(?: mode=(?:app_xhigh|voice_xhigh|off))?\\)\\r?$", "m");
}

ui.btn_test_voice.click(() => testRoute("voice", voiceScene, "语音"));
ui.btn_test_power.click(() => testRoute("power", powerScene, "电源键"));

ui.v_chatgpt_session.click(() => setRouteTarget("voice", voiceScene, "chatgpt_session"));
ui.v_gemini_session.click(() => setRouteTarget("voice", voiceScene, "gemini_session"));
ui.v_chatgpt_voice.click(() => setRouteTarget("voice", voiceScene, "chatgpt_voice"));
ui.v_chatgpt_vscreen.click(() => setRouteTarget("voice", voiceScene, "chatgpt_vscreen"));
ui.v_dot_call.click(() => setRouteTarget("voice", voiceScene, "dot_call"));
ui.v_off.click(() => setRouteTarget("voice", voiceScene, "off"));

ui.p_chatgpt_session.click(() => setRouteTarget("power", powerScene, "chatgpt_session"));
ui.p_gemini_session.click(() => setRouteTarget("power", powerScene, "gemini_session"));
ui.p_chatgpt_voice.click(() => setRouteTarget("power", powerScene, "chatgpt_voice"));
ui.p_chatgpt_vscreen.click(() => setRouteTarget("power", powerScene, "chatgpt_vscreen"));
ui.p_dot_call.click(() => setRouteTarget("power", powerScene, "dot_call"));
ui.p_off.click(() => setRouteTarget("power", powerScene, "off"));

Object.keys(xhighOptions).forEach(mode => {
    ui["xhigh_" + mode].click(() => runActionAsync(
        "sh " + LG_SCRIPT + " set-xhigh " + mode,
        "ChatGPT 全屏 · " + xhighOptions[mode].label,
        new RegExp("^CONFIG_SAVED: VOICE_XHIGH_MODE=" + mode + "\\r?$", "m")
    ));
});

ui.sb_delay.setOnSeekBarChangeListener({
    onProgressChanged: function (seekbar, progress, fromUser) {
        if (!fromUser) return;
        ui.delay_val_text.setText(progressToDelay(progress) + "s");
    },
    onStartTrackingTouch: function () { trackingDelay = true; },
    onStopTrackingTouch: function (seekbar) {
        trackingDelay = false;
        if (isSyncingUi || isDestroyed) return;
        pendingDelay = progressToDelay(seekbar.getProgress());
        flushPendingDelay();
    }
});

ui.btn_copy_log.click(() => {
    setClip(state.logs || "暂无记录");
    toast("已复制");
});

ui.emitter.on("resume", () => fetchStatusAsync(null));
fetchStatusAsync(null);
