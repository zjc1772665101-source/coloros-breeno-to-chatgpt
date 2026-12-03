"ui";

// ============================================================================
// ChatGPT / Gemini 语音唤醒控制中心 (AutoJs6 + Shizuku 免 Root 原生 UI)
// 适用：ColorOS (OPPO / 一加 / 真我) 免 Root 语音唤醒 & 电源键转发守护
// 依赖：Shizuku 已运行并已授权给 AutoJs6；核心脚本位于 /data/local/tmp/breeno2chatgpt.sh
// ============================================================================

const SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";

// 沉浸式浅色状态栏（与页面底色无缝融合）
ui.statusBarColor("#F3F6FA");
try {
    const decor = activity.getWindow().getDecorView();
    const View = android.view.View;
    decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
} catch (e) {}

ui.layout(
    <vertical bg="#F3F6FA" w="*" h="*">
        {/* 顶部标题栏 */}
        <horizontal padding="20dp 18dp 16dp 10dp" gravity="center_vertical">
            <vertical layout_weight="1">
                <text text="语音助理控制中心" textSize="22sp" textStyle="bold" textColor="#0F172A" />
                <text text="ColorOS 免 Root · 原生锁屏唤醒转发" textSize="12sp" textColor="#64748B" marginTop="2dp" />
            </vertical>
            <card id="btn_refresh" cardCornerRadius="12dp" cardElevation="0dp" cardBackgroundColor="#FFFFFF" clickable="true" foreground="?selectableItemBackground">
                <text text="刷新" textSize="13sp" textStyle="bold" textColor="#334155" padding="14dp 8dp" />
            </card>
        </horizontal>

        <scroll w="*" layout_weight="1" overScrollMode="never">
            <vertical padding="16dp 4dp 16dp 28dp">

                {/* 卡片 1：运行状态大卡 */}
                <card cardCornerRadius="20dp" cardElevation="0dp" cardBackgroundColor="#FFFFFF" w="*" marginTop="4dp">
                    <vertical padding="18dp">
                        <horizontal gravity="center_vertical">
                            <card id="status_pill" cardCornerRadius="99dp" cardElevation="0dp" cardBackgroundColor="#EEF2F6">
                                <text id="status_pill_text" text="● 正在读取状态..." textSize="12sp" textStyle="bold" textColor="#64748B" padding="10dp 4dp" />
                            </card>
                            <text id="status_meta" text="" textSize="11sp" textColor="#94A3B8" layout_weight="1" gravity="end" />
                        </horizontal>

                        <text id="status_headline" text="检测 Shizuku 与守护进程中" textSize="17sp" textStyle="bold" textColor="#0F172A" marginTop="12dp" />
                        <text id="status_subline" text="默认数字助理：读取中..." textSize="12sp" textColor="#64748B" marginTop="4dp" />

                        {/* 主操作按钮 */}
                        <card id="btn_toggle" cardCornerRadius="14dp" cardElevation="0dp" cardBackgroundColor="#0F9D58" w="*" marginTop="16dp" clickable="true" foreground="?selectableItemBackground">
                            <text id="btn_toggle_text" text="启动语音唤醒转发" textSize="15sp" textStyle="bold" textColor="#FFFFFF" gravity="center" padding="0dp 13dp" />
                        </card>

                        {/* 辅助按钮行 */}
                        <horizontal w="*" marginTop="10dp">
                            <card id="btn_restart" cardCornerRadius="12dp" cardElevation="0dp" cardBackgroundColor="#F1F5F9" layout_weight="1" marginRight="5dp" clickable="true" foreground="?selectableItemBackground">
                                <text text="重启守护" textSize="13sp" textStyle="bold" textColor="#334155" gravity="center" padding="0dp 10dp" />
                            </card>
                            <card id="btn_test" cardCornerRadius="12dp" cardElevation="0dp" cardBackgroundColor="#EEF4FF" layout_weight="1" marginLeft="5dp" clickable="true" foreground="?selectableItemBackground">
                                <text text="测试唤醒当前 AI" textSize="13sp" textStyle="bold" textColor="#1D4ED8" gravity="center" padding="0dp 10dp" />
                            </card>
                        </horizontal>
                    </vertical>
                </card>

                {/* 卡片 2：目标 AI 选择 */}
                <text text="目标 AI 助理（点击自动同步系统默认助理）" textSize="12sp" textStyle="bold" textColor="#64748B" margin="6dp 18dp 0dp 8dp" />
                <card cardCornerRadius="20dp" cardElevation="0dp" cardBackgroundColor="#FFFFFF" w="*">
                    <vertical padding="12dp">
                        {/* 选项 A：ChatGPT 锁屏浮层 */}
                        <card id="opt_chatgpt_session" cardCornerRadius="14dp" cardElevation="0dp" cardBackgroundColor="#F8FAFC" w="*" clickable="true" foreground="?selectableItemBackground">
                            <horizontal padding="14dp 12dp" gravity="center_vertical">
                                <vertical layout_weight="1">
                                    <text id="opt_chatgpt_session_title" text="ChatGPT 原生锁屏语音浮层" textSize="15sp" textStyle="bold" textColor="#0F172A" />
                                    <text text="推荐 · 息屏锁屏免解锁直接开麦对话" textSize="12sp" textColor="#64748B" marginTop="2dp" />
                                </vertical>
                                <text id="opt_chatgpt_session_check" text="" textSize="16sp" textStyle="bold" textColor="#1D4ED8" />
                            </horizontal>
                        </card>

                        {/* 选项 B：Gemini 锁屏浮层 */}
                        <card id="opt_gemini_session" cardCornerRadius="14dp" cardElevation="0dp" cardBackgroundColor="#F8FAFC" w="*" marginTop="8dp" clickable="true" foreground="?selectableItemBackground">
                            <horizontal padding="14dp 12dp" gravity="center_vertical">
                                <vertical layout_weight="1">
                                    <text id="opt_gemini_session_title" text="Gemini 原生锁屏语音浮层" textSize="15sp" textStyle="bold" textColor="#0F172A" />
                                    <text text="Google 生态 · 息屏锁屏直接开麦" textSize="12sp" textColor="#64748B" marginTop="2dp" />
                                </vertical>
                                <text id="opt_gemini_session_check" text="" textSize="16sp" textStyle="bold" textColor="#1D4ED8" />
                            </horizontal>
                        </card>

                        {/* 选项 C：ChatGPT 全屏通话 */}
                        <card id="opt_chatgpt_voice" cardCornerRadius="14dp" cardElevation="0dp" cardBackgroundColor="#F8FAFC" w="*" marginTop="8dp" clickable="true" foreground="?selectableItemBackground">
                            <horizontal padding="14dp 12dp" gravity="center_vertical">
                                <vertical layout_weight="1">
                                    <text id="opt_chatgpt_voice_title" text="ChatGPT 全屏语音通话 (/voice)" textSize="15sp" textStyle="bold" textColor="#0F172A" />
                                    <text text="直达 ChatGPT 全屏语音页（锁屏下需解锁）" textSize="12sp" textColor="#64748B" marginTop="2dp" />
                                </vertical>
                                <text id="opt_chatgpt_voice_check" text="" textSize="16sp" textStyle="bold" textColor="#1D4ED8" />
                            </horizontal>
                        </card>
                    </vertical>
                </card>

                {/* 卡片 3：触发方式与参数微调 */}
                <text text="触发与体验微调" textSize="12sp" textStyle="bold" textColor="#64748B" margin="6dp 18dp 0dp 8dp" />
                <card cardCornerRadius="20dp" cardElevation="0dp" cardBackgroundColor="#FFFFFF" w="*">
                    <vertical padding="18dp">
                        {/* 长按电源键开关 */}
                        <horizontal gravity="center_vertical">
                            <vertical layout_weight="1" marginRight="12dp">
                                <text text="长按电源键 0.5 秒唤醒" textSize="15sp" textStyle="bold" textColor="#0F172A" />
                                <text text="实时热生效，不影响「电源键 + 音量上」关机" textSize="12sp" textColor="#64748B" marginTop="2dp" />
                            </vertical>
                            <switch id="sw_power" checked="false" />
                        </horizontal>

                        <view w="*" h="1dp" bg="#F1F5F9" margin="0dp 16dp" />

                        {/* 麦克风交接延迟滑动条：步进 0.05s，范围 0.10s ~ 0.60s (progress 0..10) */}
                        <vertical>
                            <horizontal gravity="center_vertical">
                                <text text="麦克风交接延迟" textSize="15sp" textStyle="bold" textColor="#0F172A" layout_weight="1" />
                                <card cardCornerRadius="8dp" cardElevation="0dp" cardBackgroundColor="#EEF4FF">
                                    <text id="delay_val_text" text="0.25s" textSize="13sp" textStyle="bold" textColor="#1D4ED8" padding="8dp 3dp" />
                                </card>
                            </horizontal>
                            <text text="掐断小布后等待多久拉起 AI。若偶发未收音，可向右调大至 0.35s" textSize="11sp" textColor="#94A3B8" marginTop="3dp" />
                            <seekbar id="sb_delay" max="10" progress="3" marginTop="10dp" />
                            <horizontal w="*" marginTop="2dp">
                                <text text="0.10s 更快" textSize="10sp" textColor="#94A3B8" layout_weight="1" />
                                <text text="0.25s 推荐" textSize="10sp" textColor="#64748B" layout_weight="1" gravity="center" />
                                <text text="0.60s 更稳" textSize="10sp" textColor="#94A3B8" layout_weight="1" gravity="end" />
                            </horizontal>
                        </vertical>
                    </vertical>
                </card>

                {/* 卡片 4：运行日志终端 */}
                <horizontal margin="6dp 18dp 4dp 8dp" gravity="center_vertical">
                    <text text="最近运行日志" textSize="12sp" textStyle="bold" textColor="#64748B" layout_weight="1" />
                    <text id="btn_copy_log" text="复制日志" textSize="12sp" textStyle="bold" textColor="#1D4ED8" padding="6dp 2dp" clickable="true" />
                </horizontal>
                <card cardCornerRadius="18dp" cardElevation="0dp" cardBackgroundColor="#0F172A" w="*">
                    <vertical padding="14dp">
                        <text id="log_view" text="正在拉取日志..." textSize="11sp" typeface="monospace" textColor="#A7F3D0" lineSpacingExtra="3dp" />
                    </vertical>
                </card>

                <text text="重启手机后：先打开 Shizuku，再点上方启动即可恢复" textSize="11sp" textColor="#94A3B8" gravity="center" marginTop="16dp" />
            </vertical>
        </scroll>
    </vertical>
);

// ---------- 状态与工具函数 ----------
let state = {
    running: false,
    pid: "",
    mode: "chatgpt_session",
    delay: "0.25",
    power: "1",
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
        return { ok: false, out: "未检测到 AutoJs6 的 shizuku 接口，请确认已在 AutoJs6 中启用 Shizuku 权限。" };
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

function modeDisplayName(m) {
    if (m === "chatgpt_session") return "ChatGPT 原生锁屏浮层";
    if (m === "gemini_session" || m === "gemini") return "Gemini 原生锁屏浮层";
    if (m === "chatgpt_voice") return "ChatGPT 全屏语音通话";
    return m;
}

function roleDisplayName(roleStr) {
    if (!roleStr) return "未读取";
    if (roleStr.indexOf("com.openai.chatgpt") >= 0) return "ChatGPT";
    if (roleStr.indexOf("com.google.android.googlequicksearchbox") >= 0) return "Google / Gemini";
    if (roleStr.indexOf("com.heytap.speechassist") >= 0) return "小布助手";
    return roleStr.trim();
}

function paintModeOption(card, titleView, checkView, selected) {
    card.setCardBackgroundColor(colors.parseColor(selected ? "#EEF4FF" : "#F8FAFC"));
    titleView.setTextColor(colors.parseColor(selected ? "#1D4ED8" : "#0F172A"));
    checkView.setText(selected ? "✓" : "");
}

function renderUi() {
    isSyncingUi = true;
    try {
        if (!state.shizukuOk) {
            ui.status_pill.setCardBackgroundColor(colors.parseColor("#FEE2E2"));
            ui.status_pill_text.setTextColor(colors.parseColor("#DC2626"));
            ui.status_pill_text.setText("● Shizuku 异常");
            ui.status_meta.setText("");
            ui.status_headline.setText("无法连接 Shizuku 服务");
            ui.status_subline.setText("请先打开 Shizuku 启动服务，并授权给 AutoJs6 后点击右上角刷新");
            ui.btn_toggle.setCardBackgroundColor(colors.parseColor("#64748B"));
            ui.btn_toggle_text.setText("重新检测连接");
            ui.log_view.setText(state.errorMsg || "Shizuku 连接失败");
            return;
        }

        if (state.running) {
            ui.status_pill.setCardBackgroundColor(colors.parseColor("#E6F7EE"));
            ui.status_pill_text.setTextColor(colors.parseColor("#0F9D58"));
            ui.status_pill_text.setText("● 运行中");
            ui.status_meta.setText("PID " + state.pid + (state.wakeupUid ? (" · UID " + state.wakeupUid) : ""));
            ui.status_headline.setText("当前接管：" + modeDisplayName(state.mode));
            ui.btn_toggle.setCardBackgroundColor(colors.parseColor("#EF4444"));
            ui.btn_toggle_text.setText("停止转发（恢复原厂小布）");
        } else {
            ui.status_pill.setCardBackgroundColor(colors.parseColor("#EEF2F6"));
            ui.status_pill_text.setTextColor(colors.parseColor("#64748B"));
            ui.status_pill_text.setText("● 已停止");
            ui.status_meta.setText("原厂小布生效中");
            ui.status_headline.setText("语音唤醒转发未启动");
            ui.btn_toggle.setCardBackgroundColor(colors.parseColor("#0F9D58"));
            ui.btn_toggle_text.setText("启动语音唤醒转发");
        }

        ui.status_subline.setText(
            "系统默认数字助理：" + roleDisplayName(state.role) +
            "  |  电源键：" + (state.power === "1" ? "已开启" : "已关闭")
        );

        paintModeOption(ui.opt_chatgpt_session, ui.opt_chatgpt_session_title, ui.opt_chatgpt_session_check, state.mode === "chatgpt_session");
        paintModeOption(ui.opt_gemini_session, ui.opt_gemini_session_title, ui.opt_gemini_session_check, state.mode === "gemini_session" || state.mode === "gemini");
        paintModeOption(ui.opt_chatgpt_voice, ui.opt_chatgpt_voice_title, ui.opt_chatgpt_voice_check, state.mode === "chatgpt_voice");

        ui.sw_power.setChecked(state.power === "1");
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
            const cmd = "sh " + SCRIPT + " status; echo '===ROLE==='; cmd role get-role-holders android.app.role.ASSISTANT 2>/dev/null";
            const r = runShizuku(cmd);
            if (!r.ok || r.out.indexOf("STATUS=") < 0) {
                state.shizukuOk = false;
                state.errorMsg = r.out || "未找到脚本 " + SCRIPT;
            } else {
                state.shizukuOk = true;
                state.errorMsg = "";
                const parts = r.out.split("===ROLE===");
                const mainPart = parts[0] || "";
                state.role = (parts[1] || "").trim();

                state.running = /STATUS=RUNNING/.test(mainPart);
                const pidM = mainPart.match(/pid=(\d+)/);
                const modeM = mainPart.match(/mode=([a-z_]+)/);
                const delayM = mainPart.match(/delay=([0-9.]+)s/);
                const powerM = mainPart.match(/power=([01])/);
                const uidM = mainPart.match(/WAKEUP_UID=(\d+)/);

                state.pid = pidM ? pidM[1] : "";
                state.mode = modeM ? modeM[1] : "chatgpt_session";
                state.delay = delayM ? delayM[1] : "0.25";
                state.power = powerM ? powerM[1] : "1";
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
        runActionAsync("sh " + SCRIPT + " stop", "已停止，恢复原厂小布");
    } else {
        runActionAsync("sh " + SCRIPT + " start", "已启动语音唤醒转发");
    }
});

ui.btn_restart.click(() => runActionAsync("sh " + SCRIPT + " restart", "守护进程已重启"));

ui.btn_test.click(() => {
    toast("正在模拟唤醒当前 AI...");
    threads.start(() => {
        runShizuku("sh " + SCRIPT + " test");
    });
});

ui.opt_chatgpt_session.click(() => runActionAsync("sh " + SCRIPT + " set-mode chatgpt_session", "已切至 ChatGPT 锁屏浮层"));
ui.opt_gemini_session.click(() => runActionAsync("sh " + SCRIPT + " set-mode gemini_session", "已切至 Gemini 锁屏浮层"));
ui.opt_chatgpt_voice.click(() => runActionAsync("sh " + SCRIPT + " set-mode chatgpt_voice", "已切至 ChatGPT 全屏通话"));

ui.sw_power.on("check", function (checked) {
    if (isSyncingUi) return;
    const val = checked ? "1" : "0";
    runActionAsync("sh " + SCRIPT + " set-power " + val, checked ? "电源键长按唤醒已开启" : "电源键长按唤醒已关闭");
});

ui.sb_delay.setOnSeekBarChangeListener({
    onProgressChanged: function (seekbar, progress, fromUser) {
        if (!fromUser) return;
        const d = progressToDelay(progress);
        ui.delay_val_text.setText(d + "s");
    },
    onStartTrackingTouch: function () {},
    onStopTrackingTouch: function (seekbar) {
        if (isSyncingUi) return;
        const d = progressToDelay(seekbar.getProgress());
        runActionAsync("sh " + SCRIPT + " set-mode " + state.mode + " " + d, "交接延迟已保存：" + d + "s");
    }
});

ui.btn_copy_log.click(() => {
    setClip(state.logs || "(暂无日志)");
    toast("已复制运行日志到剪贴板");
});

// 页面打开立即异步拉取实时状态
fetchStatusAsync(null);
