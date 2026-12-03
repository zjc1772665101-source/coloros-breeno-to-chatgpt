"ui";

// ============================================================================
// ChatGPT / Gemini 语音唤醒控制中心 — Liquid Glass 双入口独立路由版
// 适用：ColorOS (OPPO / 一加 / 真我) 免 Root 语音唤醒 & 电源键独立映射
// 功能：语音唤醒（你好小布）与长按电源键可分别绑定 ChatGPT / Gemini / 原厂小布
// 依赖：Shizuku 已运行并授权给 AutoJs6；核心脚本位于 /data/local/tmp/breeno2chatgpt.sh
// ============================================================================

const LG_SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";

const LGColor = android.graphics.Color;
const LGView = android.view.View;
const LGMotionEvent = android.view.MotionEvent;
const LGGradient = android.graphics.drawable.GradientDrawable;
const LGLayer = android.graphics.drawable.LayerDrawable;
const LGDrawable = android.graphics.drawable.Drawable;
const LGBuild = android.os.Build;
const LGArray = java.lang.reflect.Array;
const LG_DENSITY = context.getResources().getDisplayMetrics().density;

function dp(v) {
    return Math.round(v * LG_DENSITY);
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

// 沉浸式浅色状态栏
ui.statusBarColor("#E8F0FC");
try {
    const decor = activity.getWindow().getDecorView();
    decor.setSystemUiVisibility(decor.getSystemUiVisibility() | LGView.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
} catch (e) {}

// ---------- 液态玻璃绘制工具 ----------
function makeLiquidGlass(radiusDp, bodyColors, strokeColor, strokeDp, glossTopHex) {
    const r = dp(radiusDp);
    const body = new LGGradient(LGGradient.Orientation.TL_BR, toIntColors(bodyColors));
    body.setCornerRadius(r);
    if (strokeColor && strokeDp > 0) {
        body.setStroke(Math.max(1, dp(strokeDp)), LGColor.parseColor(strokeColor));
    }

    const gloss = new LGGradient(
        LGGradient.Orientation.TOP_BOTTOM,
        toIntColors([glossTopHex || "#66FFFFFF", "#18FFFFFF", "#00FFFFFF"])
    );
    gloss.setCornerRadius(r);

    const layer = new LGLayer(toDrawableArray([body, gloss]));
    const inset = Math.max(1, dp(strokeDp || 1));
    layer.setLayerInset(1, inset, inset, inset, inset);
    return layer;
}

function makeAuroraBlob(centerHex, edgeHex) {
    const d = new LGGradient();
    d.setGradientType(LGGradient.RADIAL_GRADIENT);
    d.setColors(toIntColors([centerHex, edgeHex]));
    d.setGradientRadius(dp(190));
    return d;
}

function attachSpringTouch(view) {
    view.setOnTouchListener(new android.view.View.OnTouchListener({
        onTouch: function (v, event) {
            const act = event.getAction();
            if (act === LGMotionEvent.ACTION_DOWN) {
                v.animate().scaleX(0.97).scaleY(0.97).setDuration(80).start();
            } else if (act === LGMotionEvent.ACTION_UP || act === LGMotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1.0).scaleY(1.0).setDuration(140).start();
            }
            return false;
        }
    }));
}

// ---------- 页面布局 ----------
ui.layout(
    <frame id="root_frame" w="*" h="*" bg="#E8F0FC">
        {/* 背景极光弥散层 */}
        <frame id="aurora_layer" w="*" h="*">
            <view id="blob_blue" w="360dp" h="360dp" layout_gravity="top|left" marginLeft="-90dp" marginTop="-80dp" />
            <view id="blob_mint" w="340dp" h="340dp" layout_gravity="top|right" marginRight="-100dp" marginTop="90dp" />
            <view id="blob_violet" w="380dp" h="380dp" layout_gravity="bottom|left" marginLeft="-70dp" marginBottom="120dp" />
            <view id="blob_cyan" w="320dp" h="320dp" layout_gravity="bottom|right" marginRight="-80dp" marginBottom="-60dp" />
        </frame>

        {/* 前景内容层 */}
        <vertical w="*" h="*">
            {/* 顶部玻璃标题栏 */}
            <horizontal padding="22dp 18dp 18dp 10dp" gravity="center_vertical">
                <vertical layout_weight="1">
                    <text text="语音助理" textSize="26sp" textStyle="bold" textColor="#0B1324" />
                    <text text="ColorOS 免 Root · 双入口独立路由" textSize="12sp" textColor="#475569" marginTop="2dp" />
                </vertical>
                <frame id="btn_refresh" clickable="true">
                    <text text="↻ 刷新" textSize="13sp" textStyle="bold" textColor="#1E293B" padding="16dp 9dp" />
                </frame>
            </horizontal>

            <scroll w="*" layout_weight="1" overScrollMode="never">
                <vertical padding="16dp 6dp 16dp 34dp">

                    {/* 卡片 1：主状态液态玻璃大卡 */}
                    <vertical id="card_hero" w="*" padding="20dp" marginTop="4dp">
                        <horizontal gravity="center_vertical">
                            <frame id="status_pill">
                                <text id="status_pill_text" text="● 读取中..." textSize="12sp" textStyle="bold" textColor="#475569" padding="12dp 5dp" />
                            </frame>
                            <text id="status_meta" text="" textSize="11sp" textColor="#64748B" layout_weight="1" gravity="end" />
                        </horizontal>

                        <text id="status_headline" text="检测 Shizuku 与守护中" textSize="18sp" textStyle="bold" textColor="#0B1324" marginTop="14dp" />
                        <text id="status_subline" text="正在同步当前路由..." textSize="12sp" textColor="#475569" marginTop="5dp" />

                        <frame id="btn_toggle" w="*" marginTop="18dp" clickable="true">
                            <text id="btn_toggle_text" text="启动语音唤醒转发" textSize="15sp" textStyle="bold" textColor="#FFFFFF" gravity="center" padding="0dp 14dp" />
                        </frame>

                        <horizontal w="*" marginTop="10dp">
                            <frame id="btn_restart" layout_weight="1" clickable="true">
                                <text text="重启后台守护" textSize="13sp" textStyle="bold" textColor="#1E293B" gravity="center" padding="0dp 11dp" />
                            </frame>
                        </horizontal>
                    </vertical>

                    {/* 卡片 2：语音唤醒独立目标（2x2 液态玻璃网格） */}
                    <horizontal margin="10dp 20dp 6dp 8dp" gravity="center_vertical">
                        <text text="🎙 喊“你好小布”唤起" textSize="13sp" textStyle="bold" textColor="#334155" layout_weight="1" />
                        <frame id="btn_test_voice" clickable="true">
                            <text text="测试语音目标" textSize="11sp" textStyle="bold" textColor="#1D4ED8" padding="11dp 4dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_voice" w="*" padding="12dp">
                        <horizontal w="*">
                            <vertical id="v_chatgpt_session" layout_weight="1" marginRight="5dp" padding="14dp 13dp" clickable="true">
                                <text id="v_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="锁屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                            <vertical id="v_gemini_session" layout_weight="1" marginLeft="5dp" padding="14dp 13dp" clickable="true">
                                <text id="v_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="锁屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="9dp">
                            <vertical id="v_chatgpt_voice" layout_weight="1" marginRight="5dp" padding="14dp 13dp" clickable="true">
                                <text id="v_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="/voice 全屏通话" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                            <vertical id="v_off" layout_weight="1" marginLeft="5dp" padding="14dp 13dp" clickable="true">
                                <text id="v_off_t" text="原厂小布" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="不拦截语音唤醒" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                        </horizontal>
                    </vertical>

                    {/* 卡片 3：长按电源键独立目标（2x2 液态玻璃网格） */}
                    <horizontal margin="10dp 20dp 6dp 8dp" gravity="center_vertical">
                        <text text="🔘 长按电源键 0.5 秒唤起" textSize="13sp" textStyle="bold" textColor="#334155" layout_weight="1" />
                        <frame id="btn_test_power" clickable="true">
                            <text text="测试电源键目标" textSize="11sp" textStyle="bold" textColor="#1D4ED8" padding="11dp 4dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_power" w="*" padding="12dp">
                        <horizontal w="*">
                            <vertical id="p_chatgpt_session" layout_weight="1" marginRight="5dp" padding="14dp 13dp" clickable="true">
                                <text id="p_chatgpt_session_t" text="ChatGPT 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="锁屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                            <vertical id="p_gemini_session" layout_weight="1" marginLeft="5dp" padding="14dp 13dp" clickable="true">
                                <text id="p_gemini_session_t" text="Gemini 浮层" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="锁屏免解锁开麦" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                        </horizontal>
                        <horizontal w="*" marginTop="9dp">
                            <vertical id="p_chatgpt_voice" layout_weight="1" marginRight="5dp" padding="14dp 13dp" clickable="true">
                                <text id="p_chatgpt_voice_t" text="ChatGPT 全屏" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="/voice 全屏通话" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                            <vertical id="p_off" layout_weight="1" marginLeft="5dp" padding="14dp 13dp" clickable="true">
                                <text id="p_off_t" text="原厂小布" textSize="14sp" textStyle="bold" textColor="#0B1324" />
                                <text text="不拦截电源键" textSize="11sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                        </horizontal>
                    </vertical>

                    {/* 卡片 4：麦克风交接延迟微调 */}
                    <text text="⏱ 体验微调" textSize="13sp" textStyle="bold" textColor="#334155" margin="10dp 20dp 0dp 8dp" />
                    <vertical id="card_tuning" w="*" padding="20dp">
                        <horizontal gravity="center_vertical">
                            <text text="麦克风交接延迟" textSize="15sp" textStyle="bold" textColor="#0B1324" layout_weight="1" />
                            <frame id="delay_pill">
                                <text id="delay_val_text" text="0.25s" textSize="13sp" textStyle="bold" textColor="#1D4ED8" padding="10dp 4dp" />
                            </frame>
                        </horizontal>
                        <text text="掐断小布后等待多久拉起 AI。若偶发未收音，向右调至 0.35s" textSize="11sp" textColor="#64748B" marginTop="4dp" />
                        <seekbar id="sb_delay" max="10" progress="3" marginTop="12dp" />
                        <horizontal w="*" marginTop="2dp">
                            <text text="0.10s 更快" textSize="10sp" textColor="#64748B" layout_weight="1" />
                            <text text="0.25s 推荐" textSize="10sp" textColor="#334155" layout_weight="1" gravity="center" />
                            <text text="0.60s 更稳" textSize="10sp" textColor="#64748B" layout_weight="1" gravity="end" />
                        </horizontal>
                    </vertical>

                    {/* 卡片 5：黑曜石半透明玻璃日志卡 */}
                    <horizontal margin="10dp 20dp 6dp 8dp" gravity="center_vertical">
                        <text text="实时运行日志" textSize="12sp" textStyle="bold" textColor="#475569" layout_weight="1" />
                        <frame id="btn_copy_log" clickable="true">
                            <text text="复制日志" textSize="12sp" textStyle="bold" textColor="#1D4ED8" padding="10dp 4dp" />
                        </frame>
                    </horizontal>
                    <vertical id="card_log" w="*" padding="18dp">
                        <text id="log_view" text="正在拉取日志..." textSize="11sp" typeface="monospace" textColor="#A7F3D0" lineSpacingExtra="3dp" />
                    </vertical>

                    <text text="重启手机后：打开 Shizuku → 点此页面顶部一键启动即可恢复" textSize="11sp" textColor="#64748B" gravity="center" marginTop="18dp" />
                </vertical>
            </scroll>
        </vertical>
    </frame>
);

// ---------- 应用 Liquid Glass 材质与极光模糊 ----------
(function applyLiquidGlassTheme() {
    const rootBg = new LGGradient(
        LGGradient.Orientation.TL_BR,
        toIntColors(["#E5EFFD", "#F1F5FC", "#ECE8FC"])
    );
    ui.root_frame.setBackground(rootBg);

    ui.blob_blue.setBackground(makeAuroraBlob("#9960A5FA", "#0060A5FA"));
    ui.blob_mint.setBackground(makeAuroraBlob("#8834D399", "#0034D399"));
    ui.blob_violet.setBackground(makeAuroraBlob("#85A78BFA", "#00A78BFA"));
    ui.blob_cyan.setBackground(makeAuroraBlob("#8838BDF8", "#0038BDF8"));

    try {
        if (LGBuild.VERSION.SDK_INT >= 31) {
            const blur = android.graphics.RenderEffect.createBlurEffect(
                95.0, 95.0, android.graphics.Shader.TileMode.CLAMP
            );
            ui.aurora_layer.setRenderEffect(blur);
        }
    } catch (e) {}

    const glassCard = () => makeLiquidGlass(30, ["#BFFFFFFF", "#82FFFFFF"], "#F0FFFFFF", 1.3, "#78FFFFFF");
    ui.card_hero.setBackground(glassCard());
    ui.card_voice.setBackground(glassCard());
    ui.card_power.setBackground(glassCard());
    ui.card_tuning.setBackground(glassCard());
    ui.card_log.setBackground(makeLiquidGlass(28, ["#CC0F172A", "#B21E293B"], "#4AFFFFFF", 1.2, "#24FFFFFF"));

    ui.btn_refresh.setBackground(makeLiquidGlass(99, ["#CCFFFFFF", "#8CFFFFFF"], "#F5FFFFFF", 1.2, "#80FFFFFF"));
    ui.btn_restart.setBackground(makeLiquidGlass(99, ["#B8FFFFFF", "#7AFFFFFF"], "#E6FFFFFF", 1.1, "#66FFFFFF"));
    ui.btn_test_voice.setBackground(makeLiquidGlass(99, ["#CCDBEAFE", "#94EFF6FF"], "#CC93C5FD", 1.0, "#66FFFFFF"));
    ui.btn_test_power.setBackground(makeLiquidGlass(99, ["#CCDBEAFE", "#94EFF6FF"], "#CC93C5FD", 1.0, "#66FFFFFF"));
    ui.delay_pill.setBackground(makeLiquidGlass(99, ["#D9DBEAFE", "#99EFF6FF"], "#B393C5FD", 1.0, "#66FFFFFF"));
    ui.btn_copy_log.setBackground(makeLiquidGlass(99, ["#BFFFFFFF", "#88FFFFFF"], "#E6FFFFFF", 1.0, "#66FFFFFF"));

    [
        ui.btn_refresh, ui.btn_toggle, ui.btn_restart,
        ui.btn_test_voice, ui.btn_test_power, ui.btn_copy_log,
        ui.v_chatgpt_session, ui.v_gemini_session, ui.v_chatgpt_voice, ui.v_off,
        ui.p_chatgpt_session, ui.p_gemini_session, ui.p_chatgpt_voice, ui.p_off
    ].forEach(attachSpringTouch);
})();

// ---------- 状态管理与 Shizuku 通信 ----------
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
    if (selected) {
        if (accent === "mint") {
            box.setBackground(makeLiquidGlass(22, ["#D8D1FAE5", "#A8ECFDF5"], "#CC34D399", 1.3, "#70FFFFFF"));
            titleView.setTextColor(LGColor.parseColor("#047857"));
        } else if (accent === "slate") {
            box.setBackground(makeLiquidGlass(22, ["#DCE2E8F0", "#B0F1F5F9"], "#CC94A3B8", 1.3, "#70FFFFFF"));
            titleView.setTextColor(LGColor.parseColor("#334155"));
        } else {
            box.setBackground(makeLiquidGlass(22, ["#D6DBEAFE", "#A6EFF6FF"], "#CC60A5FA", 1.3, "#70FFFFFF"));
            titleView.setTextColor(LGColor.parseColor("#1D4ED8"));
        }
        titleView.setText("✓ " + baseTitle);
    } else {
        box.setBackground(makeLiquidGlass(22, ["#78FFFFFF", "#4AFFFFFF"], "#B3FFFFFF", 1.0, "#48FFFFFF"));
        titleView.setTextColor(LGColor.parseColor("#0B1324"));
        titleView.setText(baseTitle);
    }
}

function renderUi() {
    isSyncingUi = true;
    try {
        if (!state.shizukuOk) {
            ui.status_pill.setBackground(makeLiquidGlass(99, ["#E6FEE2E2", "#CCFECACA"], "#B3FCA5A5", 1.0, "#55FFFFFF"));
            ui.status_pill_text.setTextColor(LGColor.parseColor("#DC2626"));
            ui.status_pill_text.setText("● Shizuku 未连接");
            ui.status_meta.setText("");
            ui.status_headline.setText("无法连接 Shizuku 服务");
            ui.status_subline.setText("请先打开 Shizuku 启动服务并授权给 AutoJs6，再点右上角刷新");
            ui.btn_toggle.setBackground(makeLiquidGlass(99, ["#64748B", "#475569"], "#80FFFFFF", 1.1, "#44FFFFFF"));
            ui.btn_toggle_text.setText("重新检测连接");
            ui.log_view.setText(state.errorMsg || "Shizuku 连接失败");
            return;
        }

        if (state.running) {
            ui.status_pill.setBackground(makeLiquidGlass(99, ["#E6D1FAE5", "#CCA7F3D0"], "#CC6EE7B7", 1.0, "#66FFFFFF"));
            ui.status_pill_text.setTextColor(LGColor.parseColor("#047857"));
            ui.status_pill_text.setText("● 运行中");
            ui.status_meta.setText("PID " + state.pid + (state.wakeupUid ? (" · UID " + state.wakeupUid) : ""));
            ui.status_headline.setText("🎙 " + shortLabel(state.voice) + "  ·  🔘 " + shortLabel(state.power));
            ui.btn_toggle.setBackground(makeLiquidGlass(99, ["#F43F5E", "#E11D48"], "#8CFFFFFF", 1.2, "#4DFFFFFF"));
            ui.btn_toggle_text.setText("停止全部转发（恢复原厂小布）");
        } else {
            ui.status_pill.setBackground(makeLiquidGlass(99, ["#CCF1F5F9", "#99E2E8F0"], "#CCFFFFFF", 1.0, "#66FFFFFF"));
            ui.status_pill_text.setTextColor(LGColor.parseColor("#475569"));
            ui.status_pill_text.setText("● 已停止");
            ui.status_meta.setText("原厂小布生效中");
            ui.status_headline.setText("转发守护未启动");
            ui.btn_toggle.setBackground(makeLiquidGlass(99, ["#10B981", "#059669"], "#8CFFFFFF", 1.2, "#4DFFFFFF"));
            ui.btn_toggle_text.setText("启动双入口语音唤醒转发");
        }

        const roleName = state.role.indexOf("chatgpt") >= 0
            ? "ChatGPT"
            : (state.role.indexOf("googlequicksearchbox") >= 0 ? "Google / Gemini" : (state.role || "未读取"));
        ui.status_subline.setText("当前系统默认助理：" + roleName + "（跨 AI 唤醒时自动热切）");

        // 语音唤醒 2x2
        paintTile(ui.v_chatgpt_session, ui.v_chatgpt_session_t, "ChatGPT 浮层", state.voice === "chatgpt_session", "blue");
        paintTile(ui.v_gemini_session, ui.v_gemini_session_t, "Gemini 浮层", state.voice === "gemini_session", "mint");
        paintTile(ui.v_chatgpt_voice, ui.v_chatgpt_voice_t, "ChatGPT 全屏", state.voice === "chatgpt_voice", "blue");
        paintTile(ui.v_off, ui.v_off_t, "原厂小布", state.voice === "off", "slate");

        // 长按电源键 2x2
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
    toast("正在测试语音目标：" + shortLabel(state.voice));
    threads.start(() => { runShizuku("sh " + LG_SCRIPT + " test voice"); });
});

ui.btn_test_power.click(() => {
    if (state.power === "off") {
        toast("当前电源键设为“原厂小布”");
        return;
    }
    toast("正在测试电源键目标：" + shortLabel(state.power));
    threads.start(() => { runShizuku("sh " + LG_SCRIPT + " test power"); });
});

// 语音唤醒 4 选 1
ui.v_chatgpt_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice chatgpt_session", "语音唤醒 → ChatGPT 浮层"));
ui.v_gemini_session.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice gemini_session", "语音唤醒 → Gemini 浮层"));
ui.v_chatgpt_voice.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice chatgpt_voice", "语音唤醒 → ChatGPT 全屏"));
ui.v_off.click(() => runActionAsync("sh " + LG_SCRIPT + " set-voice off", "语音唤醒 → 保留原厂小布"));

// 长按电源键 4 选 1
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
