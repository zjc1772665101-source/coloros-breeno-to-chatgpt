// ============================================================================
// ChatGPT语音唤醒控制器.js (AutoJs6 + Shizuku 免 Root 控制器)
// 作用：脱离电脑后，直接在手机上启停 / 查日志 / 切换 ChatGPT 语音唤醒守护脚本
// 依赖：Shizuku 已运行并已授权给 AutoJs6
// ============================================================================

const SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";

function runShizuku(cmd) {
    try {
        if (typeof shizuku === "function") {
            const res = shizuku(cmd);
            if (typeof res === "string") return res;
            if (res && typeof res.result === "string") return res.result;
            if (res && typeof res.error === "string" && res.error) return "ERROR: " + res.error;
            return String(res || "");
        }
        if (typeof shizuku === "object" && shizuku && typeof shizuku.execCommand === "function") {
            const res = shizuku.execCommand(cmd);
            return (res && (res.result || res.error)) ? (res.result || res.error) : String(res || "");
        }
        return "未检测到 AutoJs6 的 shizuku 接口，请确认 AutoJs6 版本并在设置中开启 Shizuku 权限。";
    } catch (e) {
        return "Shizuku 执行失败：" + e + "\n请先打开 Shizuku 确保服务运行，并授权给 AutoJs6。";
    }
}

function showResult(title, text) {
    dialogs.alert(title, (text && text.trim()) ? text.trim() : "(无输出)");
}

function main() {
    const statusText = runShizuku("sh " + SCRIPT + " status");
    const isRunning = /STATUS=RUNNING/.test(statusText);
    const modeMatch = statusText.match(/mode=([a-z_]+)/);
    const powerMatch = statusText.match(/power=([01])/);
    const delayMatch = statusText.match(/delay=([0-9.]+)s/);
    const curMode = modeMatch ? modeMatch[1] : "chatgpt_session";
    const curPower = powerMatch ? powerMatch[1] : "1";
    const curDelay = delayMatch ? delayMatch[1] : "0.25";

    const modeLabel = curMode === "chatgpt_session"
        ? "ChatGPT锁屏浮层"
        : (curMode === "gemini_session" || curMode === "gemini" ? "Gemini锁屏浮层" : "ChatGPT全屏通话");
    const title = (isRunning ? "🟢 运行中" : "⚪ 已关闭")
        + " | " + modeLabel
        + " | 电源键:" + (curPower === "1" ? "开" : "关");

    const items = [
        isRunning ? "⏹ 关闭转发（恢复原厂小布）" : "▶ 开启语音唤醒转发",
        "🔄 重启后台守护进程",
        curPower === "1" ? "🔘 电源键长按唤醒：已开启（点此关闭）" : "🔘 电源键长按唤醒：已关闭（点此开启）",
        "📊 查看运行状态与最近日志",
        "🧪 立即测试拉起当前 AI 语音",
        "🎙 切换目标：ChatGPT 原生锁屏语音浮层",
        "✨ 切换目标：Gemini 原生锁屏语音浮层",
        "📞 切换目标：ChatGPT 全屏语音通话 (/voice)",
        "⏱ 调整麦克风交接延迟 (当前 " + curDelay + "s)"
    ];

    const idx = dialogs.select(title, items);
    if (idx < 0) return;

    switch (idx) {
        case 0:
            showResult(isRunning ? "已关闭" : "已开启",
                runShizuku("sh " + SCRIPT + (isRunning ? " stop" : " start")));
            break;
        case 1:
            showResult("重启结果", runShizuku("sh " + SCRIPT + " restart"));
            break;
        case 2: {
            const nextPower = curPower === "1" ? "0" : "1";
            showResult("电源键设置已更新", runShizuku("sh " + SCRIPT + " set-power " + nextPower));
            break;
        }
        case 3:
            showResult("运行状态与日志", statusText);
            break;
        case 4:
            toast("正在触发测试...");
            runShizuku("sh " + SCRIPT + " test");
            break;
        case 5:
            showResult("已切换至 ChatGPT 锁屏浮层", runShizuku("sh " + SCRIPT + " set-mode chatgpt_session"));
            break;
        case 6:
            showResult("已切换至 Gemini 锁屏浮层", runShizuku("sh " + SCRIPT + " set-mode gemini_session"));
            break;
        case 7:
            showResult("已切换至 ChatGPT 全屏通话", runShizuku("sh " + SCRIPT + " set-mode chatgpt_voice"));
            break;
        case 8: {
            const d = dialogs.rawInput("输入麦克风交接延迟（秒，建议 0.15 ~ 0.45）", curDelay);
            if (d && /^[0-9]+(\.[0-9]+)?$/.test(d.trim())) {
                showResult("延迟已更新", runShizuku("sh " + SCRIPT + " set-mode " + curMode + " " + d.trim()));
            }
            break;
        }
    }
}

main();
