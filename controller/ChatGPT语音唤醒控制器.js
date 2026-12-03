"ui";

// ============================================================================
// ChatGPT / Gemini 语音唤醒控制中心 — Liquid Glass Pro (光学级超大圆角液态玻璃)
// 适用：ColorOS (OPPO / 一加 / 真我) 免 Root 语音唤醒 & 电源键独立路由
// 特性：
//   - 原生 Canvas 光学液态玻璃（32dp 超大圆角 + 彩虹色散折光边 + 弧形镜面高光 + 底部焦散反光）
//   - 5 层硬件 RenderEffect 流动极光幕墙（带轻柔呼吸漂移，退出自动释放零耗电）
//   - 定制液态玻璃 SeekBar 轨道与水滴高光滑块 + OvershootInterpolator 果冻 Q 弹按压
//   - 一键切换 ☀️ 冰川浅色玻璃 / 🌙 极夜深色玻璃 双主题
// 依赖：Shizuku 已运行并授权给 AutoJs6；核心脚本 /data/local/tmp/breeno2chatgpt.sh
// ============================================================================

const LG_SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";

const LGColor = android.graphics.Color;
const LGView = android.view.View;
const LGMotionEvent = android.view.MotionEvent;
const LGPaint = android.graphics.Paint;
const LGRectF = android.graphics.RectF;
const LGPath = android.graphics.Path;
const LGShader = android.graphics.Shader;
const LGLinearGradient = android.graphics.LinearGradient;
const LGRadialGradient = android.graphics.RadialGradient;
const LGSweepGradient = android.graphics.SweepGradient;
const LGGradient = android.graphics.drawable.GradientDrawable;
const LGLayer = android.graphics.drawable.LayerDrawable;
const LGClipDrawable = android.graphics.drawable.ClipDrawable;
const LGDrawable = android.graphics.drawable.Drawable;
const LGPixelFormat = android.graphics.PixelFormat;
const LGBuild = android.os.Build;
const LGArray = java.lang.reflect.Array;
const LGObjectAnimator = android.animation.ObjectAnimator;
const LGValueAnimator = android.animation.ValueAnimator;
const LGDecelerate = android.view.animation.DecelerateInterpolator;
const LGOvershoot = android.view.animation.OvershootInterpolator;
const LGAccelerateDecelerate = android.view.animation.AccelerateDecelerateInterpolator;
const LGGravity = android.view.Gravity;
const LG_DENSITY = context.getResources().getDisplayMetrics().density;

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

function toFloatArray(numList) {
    const arr = LGArray.newInstance(java.lang.Float.TYPE, numList.length);
    for (let i = 0; i < numList.length; i++) {
        LGArray.setFloat(arr, i, numList[i]);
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

// ---------- 光学级 Canvas Liquid Glass 绘制器 ----------
// 支持：超大连续圆角、柔和环境阴影、斜向半透明玻璃本体、顶部弧形弯月高光、底部焦散反光、360° 彩虹色散折射描边
function makeOpticalGlass(opts) {
    const radiusPx = dpf(opts.radius || 30);
    const bodyColors = toIntColors(opts.body || ["#96FFFFFF", "#58FFFFFF", "#72FFFFFF"]);
    const rimColors = toIntColors(opts.rim || ["#F5FFFFFF", "#B8BAE6FD", "#70FFFFFF", "#A8C4B5FD", "#F5FFFFFF"]);
    const glossTop = LGColor.parseColor(opts.glossTop || "#7EFFFFFF");
    const glossMid = LGColor.parseColor(opts.glossMid || "#1AFFFFFF");
    const causticColor = LGColor.parseColor(opts.caustic || "#48FFFFFF");
    const strokePx = dpf(opts.stroke || 1.35);
    const padPx = dpf(opts.shadowPad || 0);
    const shadowColor = opts.shadow ? LGColor.parseColor(opts.shadow) : 0;

    try {
        return new LGDrawable({
            draw: function (canvas) {
                const b = this.getBounds();
                const w = b.width();
                const h = b.height();
                if (w <= 0 || h <= 0) return;

                const inset = strokePx * 0.6 + padPx;
                const rect = new LGRectF(inset, inset, w - inset, h - inset);
                const r = Math.min(radiusPx, Math.min(rect.width(), rect.height()) * 0.5);

                // 0. 极柔环境淡影（仅当开启 shadow 时绘制）
                if (shadowColor !== 0 && padPx > 0) {
                    const shPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                    shPaint.setStyle(LGPaint.Style.FILL);
                    shPaint.setColor(shadowColor);
                    const shRect = new LGRectF(rect.left + dpf(1), rect.top + dpf(4), rect.right - dpf(1), rect.bottom + dpf(4));
                    canvas.drawRoundRect(shRect, r, r, shPaint);
                }

                // 1. 半透明液态玻璃本体（斜向多段透光）
                const bodyPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                bodyPaint.setStyle(LGPaint.Style.FILL);
                bodyPaint.setShader(new LGLinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    bodyColors, toFloatArray([0.0, 0.55, 1.0]), LGShader.TileMode.CLAMP
                ));
                canvas.drawRoundRect(rect, r, r, bodyPaint);

                // 裁剪到圆角玻璃内部，绘制内部光学折射层
                const saveCount = canvas.save();
                const clipPath = new LGPath();
                clipPath.addRoundRect(rect, r, r, LGPath.Direction.CW);
                canvas.clipPath(clipPath);

                // 2. 顶部弧形弯月镜面高光（Curved Specular Crown）
                const crownH = Math.max(dpf(26), rect.height() * 0.44);
                const crownPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                crownPaint.setStyle(LGPaint.Style.FILL);
                crownPaint.setShader(new LGLinearGradient(
                    rect.left, rect.top, rect.left, rect.top + crownH,
                    toIntColors([opts.glossTop || "#7EFFFFFF", opts.glossMid || "#1AFFFFFF", "#00FFFFFF"]),
                    toFloatArray([0.0, 0.48, 1.0]),
                    LGShader.TileMode.CLAMP
                ));
                canvas.drawRect(rect.left, rect.top, rect.right, rect.top + crownH, crownPaint);

                // 3. 左上局部聚光点（Lens Hotspot，模拟曲面折射亮斑）
                const hotPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                hotPaint.setStyle(LGPaint.Style.FILL);
                hotPaint.setShader(new LGRadialGradient(
                    rect.left + rect.width() * 0.22,
                    rect.top + dpf(4),
                    Math.max(dpf(60), rect.width() * 0.52),
                    toIntColors([opts.hotspot || "#44FFFFFF", "#00FFFFFF"]),
                    null,
                    LGShader.TileMode.CLAMP
                ));
                canvas.drawRect(rect.left, rect.top, rect.right, rect.top + crownH * 1.1, hotPaint);

                // 4. 底部内壁焦散微反光（Caustic Bottom Rim）
                const causticH = Math.min(dpf(20), rect.height() * 0.22);
                const cPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                cPaint.setStyle(LGPaint.Style.FILL);
                cPaint.setShader(new LGLinearGradient(
                    rect.left, rect.bottom - causticH, rect.left, rect.bottom,
                    toIntColors(["#00FFFFFF", opts.caustic || "#48FFFFFF"]),
                    null,
                    LGShader.TileMode.CLAMP
                ));
                canvas.drawRect(rect.left, rect.bottom - causticH, rect.right, rect.bottom, cPaint);

                canvas.restoreToCount(saveCount);

                // 5. 360° 彩虹色散折射描边（Chromatic Specular Rim）
                const rimPaint = new LGPaint(LGPaint.ANTI_ALIAS_FLAG);
                rimPaint.setStyle(LGPaint.Style.STROKE);
                rimPaint.setStrokeWidth(strokePx);
                rimPaint.setShader(new LGSweepGradient(
                    rect.centerX(), rect.centerY(),
                    rimColors,
                    toFloatArray([0.0, 0.25, 0.5, 0.78, 1.0])
                ));
                canvas.drawRoundRect(rect, r, r, rimPaint);
            },
            setAlpha: function () {},
            setColorFilter: function () {},
            getOpacity: function () { return LGPixelFormat.TRANSLUCENT; }
        });
    } catch (e) {
        // 极端兼容兜底
        const fb = new LGGradient(LGGradient.Orientation.TL_BR, bodyColors);
        fb.setCornerRadius(radiusPx);
        return fb;
    }
}

// 定制液态玻璃 SeekBar 轨道与水滴圆珠滑块
function styleLiquidSeekBar(seekbar, darkMode) {
    try {
        const trackBg = new LGGradient(
            LGGradient.Orientation.LEFT_RIGHT,
            toIntColors(darkMode ? ["#33FFFFFF", "#22FFFFFF"] : ["#55FFFFFF", "#38CBD5E1"])
        );
        trackBg.setCornerRadius(dp(99));
        trackBg.setStroke(dp(1), LGColor.parseColor(darkMode ? "#40FFFFFF" : "#A6FFFFFF"));

        const progFill = new LGGradient(
            LGGradient.Orientation.LEFT_RIGHT,
            toIntColors(darkMode ? ["#38BDF8", "#6366F1"] : ["#3B82F6", "#06B6D4"])
        );
        progFill.setCornerRadius(dp(99));
        const progClip = new LGClipDrawable(progFill, LGGravity.LEFT, LGClipDrawable.HORIZONTAL);

        const trackLayer = new LGLayer(toDrawableArray([trackBg, progClip]));
        trackLayer.setId(0, android.R.id.background);
        trackLayer.setId(1, android.R.id.progress);
        trackLayer.setLayerInset(0, 0, dp(7), 0, dp(7));
        trackLayer.setLayerInset(1, 0, dp(7), 0, dp(7));
        seekbar.setProgressDrawable(trackLayer);

        // 水滴高光玻璃圆珠 Thumb
        const thumbOuter = new LGGradient(
            LGGradient.Orientation.TL_BR,
            toIntColors(darkMode ? ["#F8FAFC", "#CBD5E1"] : ["#FFFFFFFF", "#E0F2FE"])
        );
        thumbOuter.setShape(LGGradient.OVAL);
        thumbOuter.setSize(dp(24), dp(24));
        thumbOuter.setStroke(dp(1.5), LGColor.parseColor(darkMode ? "#9938BDF8" : "#CC3B82F6"));

        const thumbDot = new LGGradient();
        thumbDot.setShape(LGGradient.OVAL);
        thumbDot.setColor(LGColor.parseColor(darkMode ? "#38BDF8" : "#2563EB"));

        const thumbLayer = new LGLayer(toDrawableArray([thumbOuter, thumbDot]));
        thumbLayer.setLayerInset(1, dp(7), dp(7), dp(7), dp(7));
        seekbar.setThumb(thumbLayer);
        seekbar.setSplitTrack(false);
    } catch (e) {}
}

function makeAuroraBlob(centerHex, edgeHex, radiusDp) {
    const d = new LGGradient();
    d.setGradientType(LGGradient.RADIAL_GRADIENT);
    d.setColors(toIntColors([centerHex, edgeHex]));
    d.setGradientRadius(dp(radiusDp || 200));
    return d;
}

// 果冻 Q 弹水滴按压反馈（OvershootInterpolator）
function attachLiquidSpring(view) {
    view.setOnTouchListener(new android.view.View.OnTouchListener({
        onTouch: function (v, event) {
            const act = event.getAction();
            if (act === LGMotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.955).scaleY(0.955).setDuration(90).setInterpolator(new LGDecelerate()).start();
            } else if (act === LGMotionEvent.ACTION_UP || act === LGMotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1.0).scaleY(1.0).setDuration(240).setInterpolator(new LGOvershoot(2.2)).start();
            }
            return false;
        }
    }));
}

// ---------- 页面布局 ----------
ui.layout(
    <frame id="root_frame" w="*" h="*" bg="#DCE8FC">
        {/* 5 层流动极光幕墙（Android 12+ 硬件 RenderEffect 110px 模糊 + 缓慢漂移动画） */}
        <frame id="aurora_layer" w="*" h="*">
            <view id="blob_1" w="390dp" h="390dp" layout_gravity="top|left" marginLeft="-110dp" marginTop="-90dp" />
            <view id="blob_2" w="360dp" h="360dp" layout_gravity="top|right" marginRight="-110dp" marginTop="70dp" />
            <view id="blob_3" w="400dp" h="400dp" layout_gravity="center_vertical|left" marginLeft="-100dp" marginTop="40dp" />
            <view id="blob_4" w="370dp" h="370dp" layout_gravity="bottom|right" marginRight="-90dp" marginBottom="110dp" />
            <view id="blob_5" w="340dp" h="340dp" layout_gravity="bottom|left" marginLeft="30dp" marginBottom="-100dp" />
        </frame>

        {/* 前景液态玻璃内容层 */}
        <vertical w="*" h="*">
            {/* 顶部导航区 */}
            <horizontal padding="20dp 16dp 16dp 10dp" gravity="center_vertical">
                <frame id="brand_badge" w="42dp" h="42dp" marginRight="12dp">
                    <text id="brand_icon" text="✦" textSize="20sp" textStyle="bold" textColor="#1D4ED8" gravity="center" />
                </frame>
                <vertical layout_weight="1">
                    <text id="hdr_title" text="语音助理" textSize="24sp" textStyle="bold" textColor="#0B1324" />
                    <text id="hdr_sub" text="Liquid Glass · 免 Root 双入口路由" textSize="11sp" textColor="#475569" marginTop="1dp" />
                </vertical>
                <frame id="btn_theme" marginRight="8dp" clickable="true">
                    <text id="btn_theme_text" text="🌙" textSize="15sp" padding="11dp 8dp" />
                </frame>
                <frame id="btn_refresh" clickable="true">
                    <text id="btn_refresh_text" text="↻" textSize="16sp" textStyle="bold" textColor="#1E293B" padding="12dp 7dp" />
                </frame>
            </horizontal>

            <scroll w="*" layout_weight="1" overScrollMode="never">
                <vertical padding="15dp 4dp 15dp 36dp">

                    {/* 卡片 1：主状态液态玻璃 Hero 大卡 (32dp 超大圆角) */}
                    <vertical id="card_hero" w="*" padding="22dp" marginTop="4dp">
                        <horizontal gravity="center_vertical">
                            <frame id="status_pill">
                                <text id="status_pill_text" text="● 读取中..." textSize="12sp" textStyle="bold" textColor="#475569" padding="13dp 5dp" />
                            </frame>
                            <text id="status_meta" text="" textSize="11sp" textColor="#64748B" layout_weight="1" gravity="end" />
                        </horizontal>

                        <text id="status_headline" text="检测 Shizuku 与守护进程" textSize="20sp" textStyle="bold" textColor="#0B1324" marginTop="15dp" />

                        {/* 双路由状态微玻璃药丸 */}
                        <horizontal w="*" marginTop="12dp">
                            <horizontal id="pill_route_voice" layout_weight="1" marginRight="5dp" padding="12dp 9dp" gravity="center_vertical">
                                <text text="🎙" textSize="13sp" marginRight="6dp" />
                                <vertical>
                                    <text id="pill_rv_lbl" text="语音唤醒" textSize="10sp" textColor="#64748B" />
                                    <text id="pill_rv_val" text="读取中" textSize="13sp" textStyle="bold" textColor="#0B1324" />
                                </vertical>
                            </horizontal>
                            <horizontal id="pill_route_power" layout_weight="1" marginLeft="5dp" padding="12dp 9dp" gravity="center_vertical">
                                <text text="🔘" textSize="13sp" marginRight="6dp" />
                                <vertical>
                                    <text id="pill_rp_lbl" text="长按电源键" textSize="10sp" textColor="#64748B" />
                                    <text id="pill_rp_val" text="读取中" textSize="13sp" textStyle="bold" textColor="#0B1324" />
                                </vertical>
                            </horizontal>
                        </horizontal>

                        <text id="status_subline" text="默认数字助理：读取中..." textSize="11sp" textColor="#64748B" marginTop="10dp" />

                        {/* 全圆角液态胶囊主操作按钮 */}
                        <frame id="btn_toggle" w="*" marginTop="16dp" clickable="true">
                            <text id="btn_toggle_text" text="启动双入口语音唤醒" textSize="15sp" textStyle="bold" textColor="#FFFFFF" gravity="center" padding="0dp 14dp" />
                        </frame>

                        <frame id="btn_restart" w="*" marginTop="10dp" clickable="true">
                            <text id="btn_restart_text" text="重启后台守护进程" textSize="13sp" textStyle="bold" textColor="#1E293B" gravity="center" padding="0dp 11dp" />
                        </frame>
                    </vertical>

                    {/* 卡片 2：🎙 语音唤醒目标 2x2 液态玻璃卡 */}
                    <horizontal margin="10dp 22dp 6dp 8dp" gravity="center_vertical">
                        <text id="sec_voice" text="🎙 喊“你好小布”唤起" textSize="13sp" textStyle="bold" textColor="#334155" layout_weight="1" />
                        <frame id="btn_test_voice" clickable="true">
                            <text id="btn_test_voice_t" text="测试语音" textSize="11sp" textStyle="bold" textColor="#1D4ED8" padding="12dp 5dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_voice" w="*" padding="12dp">
                        <horizontal w="*">
                            <vertical id="v_chatgpt_session" layout_weight="1" marginRight="5dp" padding="15dp 14dp" clickable="true">
                                <text id="v_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="v_chatgpt_session_s" text="息屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                            <vertical id="v_gemini_session" layout_weight="1" marginLeft="5dp" padding="15dp 14dp" clickable="true">
                                <text id="v_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="v_gemini_session_s" text="息屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="10dp">
                            <vertical id="v_chatgpt_voice" layout_weight="1" marginRight="5dp" padding="15dp 14dp" clickable="true">
                                <text id="v_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="v_chatgpt_voice_s" text="/voice 全屏通话" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                            <vertical id="v_off" layout_weight="1" marginLeft="5dp" padding="15dp 14dp" clickable="true">
                                <text id="v_off_t" text="原厂小布" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="v_off_s" text="不拦截语音唤醒" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                    </vertical>

                    {/* 卡片 3：🔘 长按电源键目标 2x2 液态玻璃卡 */}
                    <horizontal margin="10dp 22dp 6dp 8dp" gravity="center_vertical">
                        <text id="sec_power" text="🔘 长按电源键 0.5 秒唤起" textSize="13sp" textStyle="bold" textColor="#334155" layout_weight="1" />
                        <frame id="btn_test_power" clickable="true">
                            <text id="btn_test_power_t" text="测试电源键" textSize="11sp" textStyle="bold" textColor="#1D4ED8" padding="12dp 5dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_power" w="*" padding="12dp">
                        <horizontal w="*">
                            <vertical id="p_chatgpt_session" layout_weight="1" marginRight="5dp" padding="15dp 14dp" clickable="true">
                                <text id="p_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="p_chatgpt_session_s" text="息屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                            <vertical id="p_gemini_session" layout_weight="1" marginLeft="5dp" padding="15dp 14dp" clickable="true">
                                <text id="p_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="p_gemini_session_s" text="息屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="10dp">
                            <vertical id="p_chatgpt_voice" layout_weight="1" marginRight="5dp" padding="15dp 14dp" clickable="true">
                                <text id="p_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="p_chatgpt_voice_s" text="/voice 全屏通话" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                            <vertical id="p_off" layout_weight="1" marginLeft="5dp" padding="15dp 14dp" clickable="true">
                                <text id="p_off_t" text="原厂小布" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text id="p_off_s" text="不拦截电源键" textSize="11sp" textColor="#64748B" marginTop="3dp" />
                            </vertical>
                        </horizontal>
                    </vertical>

                    {/* 卡片 4：液态玻璃微调卡 */}
                    <text id="sec_tuning" text="⏱ 音频交接微调" textSize="13sp" textStyle="bold" textColor="#334155" margin="10dp 22dp 0dp 8dp" />
                    <vertical id="card_tuning" w="*" padding="22dp">
                        <horizontal gravity="center_vertical">
                            <text id="delay_title" text="麦克风交接延迟" textSize="15sp" textStyle="bold" textColor="#0B1324" layout_weight="1" />
                            <frame id="delay_pill">
                                <text id="delay_val_text" text="0.25s" textSize="13sp" textStyle="bold" textColor="#1D4ED8" padding="12dp 4dp" />
                            </frame>
                        </horizontal>
                        <text id="delay_desc" text="掐断小布后等待多久拉起 AI。若偶发未收音，向右轻推至 0.35s" textSize="11sp" textColor="#64748B" marginTop="4dp" />
                        <seekbar id="sb_delay" max="10" progress="3" marginTop="14dp" paddingLeft="8dp" paddingRight="8dp" />
                        <horizontal w="*" marginTop="4dp">
                            <text id="lbl_fast" text="0.10s 极速" textSize="10sp" textColor="#64748B" layout_weight="1" />
                            <text id="lbl_mid" text="0.25s 推荐" textSize="10sp" textColor="#475569" layout_weight="1" gravity="center" />
                            <text id="lbl_safe" text="0.60s 稳妥" textSize="10sp" textColor="#64748B" layout_weight="1" gravity="end" />
                        </horizontal>
                    </vertical>

                    {/* 卡片 5：黑曜石液态玻璃日志终端 */}
                    <horizontal margin="10dp 22dp 6dp 8dp" gravity="center_vertical">
                        <text id="sec_log" text="运行日志" textSize="13sp" textStyle="bold" textColor="#334155" layout_weight="1" />
                        <frame id="btn_copy_log" clickable="true">
                            <text id="btn_copy_log_t" text="复制日志" textSize="11sp" textStyle="bold" textColor="#1D4ED8" padding="12dp 5dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_log" w="*" padding="18dp">
                        <horizontal gravity="center_vertical" marginBottom="10dp">
                            <view id="dot_r" w="9dp" h="9dp" marginRight="6dp" />
                            <view id="dot_y" w="9dp" h="9dp" marginRight="6dp" />
                            <view id="dot_g" w="9dp" h="9dp" marginRight="10dp" />
                            <text text="LIVE DAEMON STREAM" textSize="10sp" textStyle="bold" textColor="#94A3B8" />
                        </horizontal>
                        <text id="log_view" text="正在拉取日志..." textSize="11sp" typeface="monospace" textColor="#A7F3D0" lineSpacingExtra="3dp" />
                    </vertical>

                    <text id="footer_tip" text="重启手机后：先打开 Shizuku，再点顶部一键启动即可恢复" textSize="11sp" textColor="#64748B" gravity="center" marginTop="18dp" />
                </vertical>
            </scroll>
        </vertical>
    </frame>
);

// ---------- 主题状态与持久偏好 ----------
const lgStore = storages.create("liquid_glass_voice_ui");
let isDarkTheme = lgStore.get("darkMode", false);
let auroraAnimators = [];

function startAuroraDrift() {
    stopAuroraDrift();
    const specs = [
        [ui.blob_1, "translationX", -28, 36, 9500],
        [ui.blob_1, "translationY", -20, 26, 11000],
        [ui.blob_2, "translationX", 24, -34, 10500],
        [ui.blob_2, "translationY", -25, 30, 8800],
        [ui.blob_3, "translationX", -22, 32, 12000],
        [ui.blob_4, "translationY", 28, -28, 9800],
        [ui.blob_5, "translationX", 30, -24, 11500]
    ];
    for (let i = 0; i < specs.length; i++) {
        try {
            const s = specs[i];
            const anim = LGObjectAnimator.ofFloat(s[0], s[1], toFloatArray([dpf(s[2]), dpf(s[3])]));
            anim.setDuration(s[4]);
            anim.setRepeatCount(LGValueAnimator.INFINITE);
            anim.setRepeatMode(LGValueAnimator.REVERSE);
            anim.setInterpolator(new LGAccelerateDecelerate());
            anim.start();
            auroraAnimators.push(anim);
        } catch (e) {}
    }
}

function stopAuroraDrift() {
    for (let i = 0; i < auroraAnimators.length; i++) {
        try { auroraAnimators[i].cancel(); } catch (e) {}
    }
    auroraAnimators = [];
}

function applyTheme() {
    const dark = isDarkTheme;

    // 1. 状态栏与极光幕墙
    ui.statusBarColor(dark ? "#091022" : "#DCE8FC");
    try {
        const decor = activity.getWindow().getDecorView();
        let vis = decor.getSystemUiVisibility();
        if (dark) {
            vis = vis & ~LGView.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        } else {
            vis = vis | LGView.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        decor.setSystemUiVisibility(vis);
    } catch (e) {}

    ui.root_frame.setBackground(new LGGradient(
        LGGradient.Orientation.TL_BR,
        toIntColors(dark
            ? ["#070D1D", "#0E1730", "#13102B"]
            : ["#D8E8FF", "#EDF3FD", "#E6DFFC"])
    ));

    // 饱满极光色球（浅色晶透、深色霓虹极夜）
    ui.blob_1.setBackground(makeAuroraBlob(dark ? "#B02563EB" : "#B83B82F6", "#003B82F6", 205));
    ui.blob_2.setBackground(makeAuroraBlob(dark ? "#A0059669" : "#A810B981", "#0010B981", 195));
    ui.blob_3.setBackground(makeAuroraBlob(dark ? "#A57C3AED" : "#A08B5CF6", "#008B5CF6", 215));
    ui.blob_4.setBackground(makeAuroraBlob(dark ? "#A00891B2" : "#A506B6D4", "#0006B6D4", 195));
    ui.blob_5.setBackground(makeAuroraBlob(dark ? "#85DB2777" : "#80F472B6", "#00F472B6", 180));

    try {
        if (LGBuild.VERSION.SDK_INT >= 31) {
            const blur = android.graphics.RenderEffect.createBlurEffect(
                110.0, 110.0, LGShader.TileMode.CLAMP
            );
            ui.aurora_layer.setRenderEffect(blur);
        }
    } catch (e) {}

    // 2. 光学液态玻璃主卡片（32dp 超大圆角 + 彩虹折光边）
    const mainGlass = () => makeOpticalGlass(dark ? {
        radius: 32,
        body: ["#38FFFFFF", "#1EFFFFFF", "#2BFFFFFF"],
        rim: ["#78FFFFFF", "#6838BDF8", "#30FFFFFF", "#60A78BFA", "#78FFFFFF"],
        glossTop: "#36FFFFFF",
        glossMid: "#0EFFFFFF",
        hotspot: "#28FFFFFF",
        caustic: "#22FFFFFF",
        stroke: 1.35,
        shadowPad: 2,
        shadow: "#2A000000"
    } : {
        radius: 32,
        body: ["#A2FFFFFF", "#62FFFFFF", "#80FFFFFF"],
        rim: ["#FAFFFFFF", "#C893C5FD", "#80FFFFFF", "#B8C4B5FD", "#FAFFFFFF"],
        glossTop: "#85FFFFFF",
        glossMid: "#1EFFFFFF",
        hotspot: "#52FFFFFF",
        caustic: "#50FFFFFF",
        stroke: 1.45,
        shadowPad: 2,
        shadow: "#142563EB"
    });

    ui.card_hero.setBackground(mainGlass());
    ui.card_voice.setBackground(mainGlass());
    ui.card_power.setBackground(mainGlass());
    ui.card_tuning.setBackground(mainGlass());

    // 3. 黑曜石液态玻璃日志终端（30dp 超大圆角）
    ui.card_log.setBackground(makeOpticalGlass({
        radius: 30,
        body: dark ? ["#96060B18", "#780B1327", "#880F172A"] : ["#C60B1324", "#A8162036", "#BC0F172A"],
        rim: ["#66FFFFFF", "#6038BDF8", "#30FFFFFF", "#58A78BFA", "#66FFFFFF"],
        glossTop: "#2AFFFFFF",
        glossMid: "#0AFFFFFF",
        hotspot: "#1CFFFFFF",
        caustic: "#1E38BDF8",
        stroke: 1.25
    }));

    // 终端三色玻璃圆点
    const mkDot = (hex) => {
        const d = new LGGradient();
        d.setShape(LGGradient.OVAL);
        d.setColor(LGColor.parseColor(hex));
        return d;
    };
    ui.dot_r.setBackground(mkDot("#FB7185"));
    ui.dot_y.setBackground(mkDot("#FBBF24"));
    ui.dot_g.setBackground(mkDot("#34D399"));

    // 4. 顶部玻璃徽章与按钮胶囊
    const pillGlass = () => makeOpticalGlass(dark ? {
        radius: 99,
        body: ["#40FFFFFF", "#22FFFFFF", "#30FFFFFF"],
        rim: ["#80FFFFFF", "#6638BDF8", "#36FFFFFF", "#60A78BFA", "#80FFFFFF"],
        glossTop: "#3EFFFFFF",
        caustic: "#20FFFFFF",
        stroke: 1.2
    } : {
        radius: 99,
        body: ["#B8FFFFFF", "#78FFFFFF", "#98FFFFFF"],
        rim: ["#FAFFFFFF", "#C093C5FD", "#8CFFFFFF", "#B0C4B5FD", "#FAFFFFFF"],
        glossTop: "#8EFFFFFF",
        caustic: "#48FFFFFF",
        stroke: 1.3
    });

    ui.brand_badge.setBackground(makeOpticalGlass(dark ? {
        radius: 16,
        body: ["#4838BDF8", "#306366F1", "#388B5CF6"],
        rim: ["#99FFFFFF", "#8838BDF8", "#44FFFFFF", "#88A78BFA", "#99FFFFFF"],
        glossTop: "#44FFFFFF",
        stroke: 1.3
    } : {
        radius: 16,
        body: ["#CCDBEAFE", "#96E0F2FE", "#B8EDE9FE"],
        rim: ["#FAFFFFFF", "#CC60A5FA", "#A6FFFFFF", "#B8A78BFA", "#FAFFFFFF"],
        glossTop: "#8CFFFFFF",
        stroke: 1.3
    }));

    ui.btn_theme.setBackground(pillGlass());
    ui.btn_refresh.setBackground(pillGlass());
    ui.btn_restart.setBackground(pillGlass());
    ui.btn_copy_log.setBackground(pillGlass());

    const bluePill = () => makeOpticalGlass(dark ? {
        radius: 99,
        body: ["#4C3B82F6", "#302563EB", "#400EA5E9"],
        rim: ["#8893C5FD", "#6638BDF8", "#44FFFFFF", "#66818CF8", "#8893C5FD"],
        glossTop: "#36FFFFFF",
        stroke: 1.15
    } : {
        radius: 99,
        body: ["#CCDBEAFE", "#94EFF6FF", "#B8E0F2FE"],
        rim: ["#F2FFFFFF", "#CC60A5FA", "#99FFFFFF", "#B893C5FD", "#F2FFFFFF"],
        glossTop: "#7AFFFFFF",
        stroke: 1.15
    });
    ui.btn_test_voice.setBackground(bluePill());
    ui.btn_test_power.setBackground(bluePill());
    ui.delay_pill.setBackground(bluePill());

    // 主卡内部双路由微玻璃药丸
    const subPill = () => makeOpticalGlass(dark ? {
        radius: 20,
        body: ["#28FFFFFF", "#16FFFFFF", "#22FFFFFF"],
        rim: ["#58FFFFFF", "#4838BDF8", "#22FFFFFF", "#44A78BFA", "#58FFFFFF"],
        glossTop: "#26FFFFFF",
        caustic: "#16FFFFFF",
        stroke: 1.1
    } : {
        radius: 20,
        body: ["#88FFFFFF", "#50FFFFFF", "#6EFFFFFF"],
        rim: ["#F0FFFFFF", "#A893C5FD", "#70FFFFFF", "#9EC4B5FD", "#F0FFFFFF"],
        glossTop: "#70FFFFFF",
        caustic: "#3AFFFFFF",
        stroke: 1.15
    });
    ui.pill_route_voice.setBackground(subPill());
    ui.pill_route_power.setBackground(subPill());

    // 5. 文字配色同步
    const primary = LGColor.parseColor(dark ? "#F8FAFC" : "#0B1324");
    const secondary = LGColor.parseColor(dark ? "#94A3B8" : "#475569");
    const muted = LGColor.parseColor(dark ? "#94A3B8" : "#64748B");
    const accent = LGColor.parseColor(dark ? "#7DD3FC" : "#1D4ED8");

    ui.btn_theme_text.setText(dark ? "☀️" : "🌙");
    ui.brand_icon.setTextColor(accent);
    ui.hdr_title.setTextColor(primary);
    ui.hdr_sub.setTextColor(secondary);
    ui.btn_refresh_text.setTextColor(primary);
    ui.status_headline.setTextColor(primary);
    ui.status_meta.setTextColor(muted);
    ui.status_subline.setTextColor(muted);
    ui.pill_rv_lbl.setTextColor(muted);
    ui.pill_rp_lbl.setTextColor(muted);
    ui.pill_rv_val.setTextColor(primary);
    ui.pill_rp_val.setTextColor(primary);
    ui.btn_restart_text.setTextColor(primary);
    ui.sec_voice.setTextColor(secondary);
    ui.sec_power.setTextColor(secondary);
    ui.sec_tuning.setTextColor(secondary);
    ui.sec_log.setTextColor(secondary);
    ui.btn_test_voice_t.setTextColor(accent);
    ui.btn_test_power_t.setTextColor(accent);
    ui.btn_copy_log_t.setTextColor(accent);
    ui.delay_title.setTextColor(primary);
    ui.delay_val_text.setTextColor(accent);
    ui.delay_desc.setTextColor(muted);
    ui.lbl_fast.setTextColor(muted);
    ui.lbl_mid.setTextColor(secondary);
    ui.lbl_safe.setTextColor(muted);
    ui.footer_tip.setTextColor(muted);

    [
        ui.v_chatgpt_session_s, ui.v_gemini_session_s, ui.v_chatgpt_voice_s, ui.v_off_s,
        ui.p_chatgpt_session_s, ui.p_gemini_session_s, ui.p_chatgpt_voice_s, ui.p_off_s
    ].forEach(v => v.setTextColor(muted));

    // 6. 液态玻璃 SeekBar 换肤
    styleLiquidSeekBar(ui.sb_delay, dark);
}

// 绑定弹性微交互
[
    ui.btn_theme, ui.btn_refresh, ui.btn_toggle, ui.btn_restart,
    ui.btn_test_voice, ui.btn_test_power, ui.btn_copy_log,
    ui.v_chatgpt_session, ui.v_gemini_session, ui.v_chatgpt_voice, ui.v_off,
    ui.p_chatgpt_session, ui.p_gemini_session, ui.p_chatgpt_voice, ui.p_off
].forEach(attachLiquidSpring);

applyTheme();
startAuroraDrift();

// 退出时干净释放动画
ui.emitter.on("destroy", stopAuroraDrift);
events.on("exit", stopAuroraDrift);

// ---------- 状态与 Shizuku 通信 ----------
let state = {
    running: false,
    pid: "",
    voice: "chatgpt_session",
    power: "gemini_session",
    delay: "0.25",
    wakeupUid: "",
    role: "",
    logs: "",
    shizukuOk: true,
    errorMsg: ""
};
let isSyncingUi = false;
let isBusy = false;

function runShizuku(cmd) {
    try {
        if (typeof shizuku === "function") {
            const res = shizuku(cmd);
            if (typeof res === "string") return { ok: true, out: res };
            if (res && res.code === 0 && typeof res.result === "string") return { ok: true, out: res.result };
            if (res && typeof res.result === "string" && res.result.trim()) return { ok: true, out: res.result };
            if (res && typeof res.error === "string" && res.error.trim()) return { ok: false, out: res.error };
            return { ok: true, out: String(res || "") };
        }
        if (typeof shizuku === "object" && shizuku && typeof shizuku.execCommand === "function") {
            const res = shizuku.execCommand(cmd);
            if (res && res.error && String(res.error).trim()) return { ok: false, out: String(res.error) };
            return { ok: true, out: String((res && res.result) || "") };
        }
        return { ok: false, out: "未检测到 AutoJs6 的 shizuku 接口，请确认已在 AutoJs6 中开启 Shizuku 权限。" };
    } catch (e) {
        return { ok: false, out: "Shizuku 未运行或未授权：" + e };
    }
}

function progressToDelay(p) {
    return (0.10 + p * 0.05).toFixed(2);
}

function delayToProgress(delayStr) {
    const v = parseFloat(delayStr);
    if (isNaN(v)) return 3;
    const p = Math.round((v - 0.10) / 0.05);
    return Math.max(0, Math.min(10, p));
}

function shortLabel(target) {
    if (target === "chatgpt_session") return "ChatGPT 浮层";
    if (target === "gemini_session" || target === "gemini") return "Gemini 浮层";
    if (target === "chatgpt_voice") return "ChatGPT 全屏";
    return "原厂小布";
}

function paintTile(box, titleView, baseTitle, selected, accent) {
    const dark = isDarkTheme;
    if (selected) {
        if (accent === "mint") {
            box.setBackground(makeOpticalGlass(dark ? {
                radius: 24,
                body: ["#6610B981", "#3D059669", "#5234D399"],
                rim: ["#CC6EE7B7", "#A834D399", "#55FFFFFF", "#9910B981", "#CC6EE7B7"],
                glossTop: "#44FFFFFF",
                caustic: "#306EE7B7",
                stroke: 1.4
            } : {
                radius: 24,
                body: ["#D2D1FAE5", "#9EE6FFF5", "#BCA7F3D0"],
                rim: ["#FAFFFFFF", "#CC34D399", "#A8FFFFFF", "#B86EE7B7", "#FAFFFFFF"],
                glossTop: "#7EFFFFFF",
                caustic: "#4834D399",
                stroke: 1.4
            }));
            titleView.setTextColor(LGColor.parseColor(dark ? "#A7F3D0" : "#047857"));
        } else if (accent === "slate") {
            box.setBackground(makeOpticalGlass(dark ? {
                radius: 24,
                body: ["#5894A3B8", "#3864748B", "#48475569"],
                rim: ["#AAFFFFFF", "#88CBD5E1", "#44FFFFFF", "#7794A3B8", "#AAFFFFFF"],
                glossTop: "#36FFFFFF",
                stroke: 1.35
            } : {
                radius: 24,
                body: ["#D8E2E8F0", "#A8F1F5F9", "#C4CBD5E1"],
                rim: ["#FAFFFFFF", "#CC94A3B8", "#A0FFFFFF", "#B8CBD5E1", "#FAFFFFFF"],
                glossTop: "#7AFFFFFF",
                stroke: 1.35
            }));
            titleView.setTextColor(LGColor.parseColor(dark ? "#F1F5F9" : "#334155"));
        } else {
            box.setBackground(makeOpticalGlass(dark ? {
                radius: 24,
                body: ["#663B82F6", "#3D2563EB", "#550EA5E9"],
                rim: ["#CC93C5FD", "#B038BDF8", "#55FFFFFF", "#99818CF8", "#CC93C5FD"],
                glossTop: "#44FFFFFF",
                caustic: "#3038BDF8",
                stroke: 1.4
            } : {
                radius: 24,
                body: ["#D4DBEAFE", "#A0EFF6FF", "#BEE0F2FE"],
                rim: ["#FAFFFFFF", "#CC60A5FA", "#A8FFFFFF", "#B8818CF8", "#FAFFFFFF"],
                glossTop: "#82FFFFFF",
                caustic: "#4860A5FA",
                stroke: 1.4
            }));
            titleView.setTextColor(LGColor.parseColor(dark ? "#BAE6FD" : "#1D4ED8"));
        }
        titleView.setText("✓ " + baseTitle);
    } else {
        box.setBackground(makeOpticalGlass(dark ? {
            radius: 24,
            body: ["#24FFFFFF", "#12FFFFFF", "#1CFFFFFF"],
            rim: ["#4DFFFFFF", "#3838BDF8", "#1EFFFFFF", "#38A78BFA", "#4DFFFFFF"],
            glossTop: "#20FFFFFF",
            caustic: "#12FFFFFF",
            stroke: 1.05
        } : {
            radius: 24,
            body: ["#72FFFFFF", "#3EFFFFFF", "#5CFFFFFF"],
            rim: ["#E6FFFFFF", "#9493C5FD", "#66FFFFFF", "#8CC4B5FD", "#E6FFFFFF"],
            glossTop: "#5EFFFFFF",
            caustic: "#32FFFFFF",
            stroke: 1.1
        }));
        titleView.setTextColor(LGColor.parseColor(dark ? "#E2E8F0" : "#0B1324"));
        titleView.setText(baseTitle);
    }
}

function renderUi() {
    isSyncingUi = true;
    const dark = isDarkTheme;
    try {
        if (!state.shizukuOk) {
            ui.status_pill.setBackground(makeOpticalGlass({
                radius: 99,
                body: dark ? ["#66EF4444", "#40DC2626", "#52F43F5E"] : ["#E0FEE2E2", "#BBFECACA", "#D4FCA5A5"],
                rim: ["#CCFCA5A5", "#99F87171", "#55FFFFFF", "#99FCA5A5", "#CCFCA5A5"],
                glossTop: "#44FFFFFF",
                stroke: 1.1
            }));
            ui.status_pill_text.setTextColor(LGColor.parseColor(dark ? "#FECACA" : "#DC2626"));
            ui.status_pill_text.setText("● Shizuku 未连接");
            ui.status_meta.setText("");
            ui.status_headline.setText("无法连接 Shizuku 服务");
            ui.pill_rv_val.setText("--");
            ui.pill_rp_val.setText("--");
            ui.status_subline.setText("请先打开 Shizuku 启动服务并授权给 AutoJs6，再点右上角刷新");
            ui.btn_toggle.setBackground(makeOpticalGlass({
                radius: 99,
                body: ["#CC64748B", "#B8475569", "#CC334155"],
                rim: ["#AAFFFFFF", "#80CBD5E1", "#44FFFFFF", "#8094A3B8", "#AAFFFFFF"],
                glossTop: "#46FFFFFF",
                stroke: 1.25
            }));
            ui.btn_toggle_text.setText("重新检测连接");
            ui.log_view.setText(state.errorMsg || "Shizuku 连接失败");
            return;
        }

        if (state.running) {
            ui.status_pill.setBackground(makeOpticalGlass({
                radius: 99,
                body: dark ? ["#6610B981", "#42059669", "#5534D399"] : ["#E0D1FAE5", "#B8A7F3D0", "#D0ECFDF5"],
                rim: ["#CC6EE7B7", "#A834D399", "#66FFFFFF", "#996EE7B7", "#CC6EE7B7"],
                glossTop: "#55FFFFFF",
                stroke: 1.1
            }));
            ui.status_pill_text.setTextColor(LGColor.parseColor(dark ? "#A7F3D0" : "#047857"));
            ui.status_pill_text.setText("● 守护运行中");
            ui.status_meta.setText("PID " + state.pid + (state.wakeupUid ? (" · UID " + state.wakeupUid) : ""));
            ui.status_headline.setText("双入口液态接管已激活");
            ui.btn_toggle.setBackground(makeOpticalGlass({
                radius: 99,
                body: ["#E8F43F5E", "#D8E11D48", "#E4FB7185"],
                rim: ["#CCFFFFFF", "#A8FDA4AF", "#66FFFFFF", "#A8FDA4AF", "#CCFFFFFF"],
                glossTop: "#55FFFFFF",
                caustic: "#38FDA4AF",
                stroke: 1.3
            }));
            ui.btn_toggle_text.setText("停止全部转发（恢复原厂小布）");
        } else {
            ui.status_pill.setBackground(makeOpticalGlass({
                radius: 99,
                body: dark ? ["#40FFFFFF", "#26FFFFFF", "#32FFFFFF"] : ["#CCF1F5F9", "#98E2E8F0", "#B8F8FAFC"],
                rim: ["#99FFFFFF", "#77CBD5E1", "#55FFFFFF", "#77CBD5E1", "#99FFFFFF"],
                glossTop: "#55FFFFFF",
                stroke: 1.1
            }));
            ui.status_pill_text.setTextColor(LGColor.parseColor(dark ? "#CBD5E1" : "#475569"));
            ui.status_pill_text.setText("● 已停止");
            ui.status_meta.setText("原厂小布生效中");
            ui.status_headline.setText("语音唤醒转发已暂停");
            ui.btn_toggle.setBackground(makeOpticalGlass({
                radius: 99,
                body: ["#E610B981", "#D8059669", "#E234D399"],
                rim: ["#CCFFFFFF", "#A86EE7B7", "#66FFFFFF", "#A86EE7B7", "#CCFFFFFF"],
                glossTop: "#55FFFFFF",
                caustic: "#386EE7B7",
                stroke: 1.3
            }));
            ui.btn_toggle_text.setText("启动双入口语音唤醒转发");
        }

        ui.pill_rv_val.setText(shortLabel(state.voice));
        ui.pill_rp_val.setText(shortLabel(state.power));

        const roleName = state.role.indexOf("chatgpt") >= 0
            ? "ChatGPT"
            : (state.role.indexOf("googlequicksearchbox") >= 0 ? "Google / Gemini" : (state.role || "未读取"));
        ui.status_subline.setText("系统默认数字助理：" + roleName + "  ·  跨 AI 触发自动热切");

        paintTile(ui.v_chatgpt_session, ui.v_chatgpt_session_t, "ChatGPT 浮层", state.voice === "chatgpt_session", "blue");
        paintTile(ui.v_gemini_session, ui.v_gemini_session_t, "Gemini 浮层", state.voice === "gemini_session", "mint");
        paintTile(ui.v_chatgpt_voice, ui.v_chatgpt_voice_t, "ChatGPT 全屏", state.voice === "chatgpt_voice", "blue");
        paintTile(ui.v_off, ui.v_off_t, "原厂小布", state.voice === "off", "slate");

        paintTile(ui.p_chatgpt_session, ui.p_chatgpt_session_t, "ChatGPT 浮层", state.power === "chatgpt_session", "blue");
        paintTile(ui.p_gemini_session, ui.p_gemini_session_t, "Gemini 浮层", state.power === "gemini_session", "mint");
        paintTile(ui.p_chatgpt_voice, ui.p_chatgpt_voice_t, "ChatGPT 全屏", state.power === "chatgpt_voice", "blue");
        paintTile(ui.p_off, ui.p_off_t, "原厂小布", state.power === "off", "slate");

        ui.delay_val_text.setText(state.delay + "s");
        ui.sb_delay.setProgress(delayToProgress(state.delay));
        ui.log_view.setText(state.logs && state.logs.trim() ? state.logs.trim() : "(暂无唤醒记录)");
    } finally {
        isSyncingUi = false;
    }
}

function fetchStatusAsync(hintToast) {
    if (isBusy) return;
    isBusy = true;
    threads.start(function () {
        try {
            const cmd = "sh " + LG_SCRIPT + " status; echo '===ROLE==='; cmd role get-role-holders android.app.role.ASSISTANT 2>/dev/null";
            const r = runShizuku(cmd);
            if (!r.ok || r.out.indexOf("STATUS=") < 0) {
                state.shizukuOk = false;
                state.errorMsg = r.out || "未找到脚本 " + LG_SCRIPT;
            } else {
                state.shizukuOk = true;
                state.errorMsg = "";
                const parts = r.out.split("===ROLE===");
                const mainPart = parts[0] || "";
                state.role = (parts[1] || "").trim();

                state.running = /STATUS=RUNNING/.test(mainPart);
                const pidM = mainPart.match(/pid=(\d+)/);
                const voiceM = mainPart.match(/voice=([a-z_]+)/);
                const powerM = mainPart.match(/power=([a-z_]+)/);
                const delayM = mainPart.match(/delay=([0-9.]+)s/);
                const uidM = mainPart.match(/WAKEUP_UID=(\d+)/);

                state.pid = pidM ? pidM[1] : "";
                state.voice = voiceM ? voiceM[1] : "chatgpt_session";
                state.power = powerM ? powerM[1] : "gemini_session";
                state.delay = delayM ? delayM[1] : "0.25";
                state.wakeupUid = uidM ? uidM[1] : "";

                const logSplit = mainPart.split("--- RECENT LOG ---");
                state.logs = logSplit.length > 1 ? logSplit[1].trim() : "";
            }
            ui.run(function () {
                renderUi();
                if (hintToast) toast(hintToast);
            });
        } finally {
            isBusy = false;
        }
    });
}

function runActionAsync(shellCmd, okToast) {
    if (isBusy) {
        toast("正在执行上一条指令，请稍候...");
        return;
    }
    isBusy = true;
    threads.start(function () {
        try {
            const r = runShizuku(shellCmd);
            if (!r.ok) {
                ui.run(() => toast("执行失败：" + r.out));
            }
        } finally {
            isBusy = false;
            fetchStatusAsync(okToast);
        }
    });
}

// ---------- 事件绑定 ----------
ui.btn_theme.click(() => {
    isDarkTheme = !isDarkTheme;
    lgStore.put("darkMode", isDarkTheme);
    applyTheme();
    renderUi();
    toast(isDarkTheme ? "已切换：极夜深色液态玻璃" : "已切换：冰川浅色液态玻璃");
});

ui.btn_refresh.click(() => fetchStatusAsync("已刷新"));

ui.btn_toggle.click(() => {
    if (!state.shizukuOk) {
        fetchStatusAsync("重新检测完成");
        return;
    }
    if (state.running) {
        runActionAsync("sh " + LG_SCRIPT + " stop", "已停止，恢复原厂小布");
    } else {
        runActionAsync("sh " + LG_SCRIPT + " start", "已启动双入口转发守护");
    }
});

ui.btn_restart.click(() => runActionAsync("sh " + LG_SCRIPT + " restart", "守护进程已重启"));

ui.btn_test_voice.click(() => {
    if (state.voice === "off") {
        toast("当前语音唤醒设为“原厂小布”");
        return;
    }
    toast("测试语音目标：" + shortLabel(state.voice));
    threads.start(() => { runShizuku("sh " + LG_SCRIPT + " test voice"); });
});

ui.btn_test_power.click(() => {
    if (state.power === "off") {
        toast("当前电源键设为“原厂小布”");
        return;
    }
    toast("测试电源键目标：" + shortLabel(state.power));
    threads.start(() => { runShizuku("sh " + LG_SCRIPT + " test power"); });
});

ui.v_chatgpt_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice chatgpt_session", "语音唤醒 → ChatGPT 浮层"));
ui.v_gemini_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice gemini_session", "语音唤醒 → Gemini 浮层"));
ui.v_chatgpt_voice.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice chatgpt_voice", "语音唤醒 → ChatGPT 全屏"));
ui.v_off.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice off", "语音唤醒 → 保留原厂小布"));

ui.p_chatgpt_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-power-target chatgpt_session", "长按电源键 → ChatGPT 浮层"));
ui.p_gemini_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-power-target gemini_session", "长按电源键 → Gemini 浮层"));
ui.p_chatgpt_voice.click(() => runActionAsync("sh " + LG_SCRIPT + " set-power-target chatgpt_voice", "长按电源键 → ChatGPT 全屏"));
ui.p_off.click(() => runActionAsync("sh " + LG_SCRIPT + " set-power-target off", "长按电源键 → 保留原厂小布"));

ui.sb_delay.setOnSeekBarChangeListener({
    onProgressChanged: function (seekbar, progress, fromUser) {
        if (!fromUser) return;
        ui.delay_val_text.setText(progressToDelay(progress) + "s");
    },
    onStartTrackingTouch: function () {},
    onStopTrackingTouch: function (seekbar) {
        if (isSyncingUi) return;
        const d = progressToDelay(seekbar.getProgress());
        runActionAsync("sh " + LG_SCRIPT + " set-delay " + d, "交接延迟已保存：" + d + "s");
    }
});

ui.btn_copy_log.click(() => {
    setClip(state.logs || "(暂无日志)");
    toast("已复制运行日志到剪贴板");
});

fetchStatusAsync(null);
