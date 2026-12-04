// ============================================================================
// ChatGPT 语音唤醒 · 免 Root 开机自动恢复 / 桌面一键静默启动脚本
// 用途：
//   1. 配合 AutoJs6「定时任务 → 广播触发 → 开机启动」+ Shizuku-Next「开机自动启动」，
//      手机重启连上 Wi-Fi 后 0 点击自动恢复常驻 Java 热引擎；
//   2. 也可直接创建桌面快捷方式，点击后无需打开界面、无需先切进 Shizuku，
//      自动唤醒 Shizuku-Next 并幂等启动 /data/local/tmp/breeno2chatgpt.sh。
// 特点：跑完立刻退出，平时 0 驻留、0 耗电、100% 源码透明。
// ============================================================================

const BOOT_SCRIPT = "/data/local/tmp/breeno2chatgpt.sh";
const STATE_DIR = "/data/local/tmp/breeno2chatgpt.state";
const PING_COMMAND = "timeout -k 0.5 8 env CLASSPATH=/data/local/tmp/vdisplay.dex app_process64 /system/bin VDisplayHelper ctrl PING";
const SHIZUKU_PKG = "moe.shizuku.privileged.api";
const SHIZUKU_START_ACTION = "moe.shizuku.privileged.api.START";
const MAX_WAIT_MS = 120000;
const POLL_INTERVAL_MS = 2500;
const BROADCAST_INTERVAL_MS = 12000;
const MAX_BROADCASTS = 4;

// 防止开机广播与手动点击并发重入
(function guardSingleInstance() {
    try {
        const me = engines.myEngine();
        const mySrc = String(me.getSource());
        const list = engines.all();
        for (let i = 0; i < list.length; i++) {
            const eng = list[i];
            if (eng.id !== me.id && String(eng.getSource()) === mySrc) {
                exit();
            }
        }
    } catch (e) {}
})();

function execShizukuCmd(cmd) {
    try {
        let res;
        if (typeof shizuku === "function") res = shizuku(cmd);
        else if (typeof shizuku === "object" && shizuku && typeof shizuku.execCommand === "function") {
            res = shizuku.execCommand(cmd);
        }
        if (!res || res.code !== 0) {
            const detail = res && (res.error || res.result);
            return { ok: false, out: detail ? String(detail).trim() : ("code=" + (res ? res.code : "null")) };
        }
        return { ok: true, out: String(res.result || "") };
    } catch (e) {
        return { ok: false, out: String(e) };
    }
}

function isShizukuReady() {
    try {
        if (typeof shizuku === "object" && shizuku && typeof shizuku.isOperational === "function") {
            if (!shizuku.isOperational()) return false;
        }
    } catch (e) {}
    const probe = execShizukuCmd("id -u");
    return probe.ok && probe.out.trim() === "2000";
}

function triggerShizukuNextStart() {
    try {
        const intent = new android.content.Intent(SHIZUKU_START_ACTION);
        intent.setPackage(SHIZUKU_PKG);
        context.sendBroadcast(intent);
        return true;
    } catch (e) {
        return false;
    }
}

function shellQuote(value) {
    return "'" + value.replace(/'/g, "'\\''") + "'";
}

function reportRecovery(status, pid, message, detail) {
    const summary = detail.replace(/[\u0000-\u001f\u007f\u2028\u2029]+/g, " ").trim().slice(0, 240);
    const entry = new Date().toISOString() + " " + status + " pid=" + (pid || "-") + " " + summary;
    const recorded = execShizukuCmd("umask 077; dir=" + shellQuote(STATE_DIR) +
        "; mkdir -p \"$dir\" || exit 1; ( flock -x 7 || exit 1; " +
        "log=\"$dir/boot_recovery.log\"; tmp=\"$log.tmp\"; " +
        "{ if [ -e \"$log\" ]; then tail -n 19 \"$log\" || exit 1; fi; " +
        "printf '%s\\n' " + shellQuote(entry) + "; } >\"$tmp\" && mv -f \"$tmp\" \"$log\"" +
        " ) 7>>\"$dir/boot_recovery.lock\"");
    toast(message + (pid ? "（PID " + pid + "）" : "") + (recorded.ok ? "" : "（恢复日志写入失败）"));
    return status !== "START_FAILED";
}

function isShellDaemon(pid) {
    const args = execShizukuCmd("COLUMNS=4096 ps -w -o args -p " + pid + " 2>/dev/null" +
        " || COLUMNS=4096 ps -o args -p " + pid + " 2>/dev/null");
    if (!args.ok) return false;
    return args.out.split(/\r?\n/).some(function (line) {
        const command = line.trim();
        return command === "sh " + BOOT_SCRIPT + " _daemon" ||
            command === "/system/bin/sh " + BOOT_SCRIPT + " _daemon";
    });
}

function ensureDaemonRunning() {
    const st = execShizukuCmd("sh " + BOOT_SCRIPT + " status");
    let running = st.ok && st.out.match(/^STATUS=RUNNING[ \t]+pid=([1-9]\d*)(?=[ \t\r\n]|$)/);
    if (!running) {
        const start = execShizukuCmd("sh " + BOOT_SCRIPT + " start");
        running = start.ok && start.out.trim().match(/^STARTED \(pid=([1-9]\d*)(?:,[^\r\n]*)?\)$/);
        if (!running) {
            return reportRecovery("START_FAILED", null, "ChatGPT 语音守护启动失败", start.out || "未收到 STARTED 回执");
        }
    }

    const pid = running[1];
    const ping = execShizukuCmd(PING_COMMAND);
    if (ping.ok && ping.out.trim() === "PONG pid=" + pid) {
        return reportRecovery("HOT_ENGINE_READY", pid, "ChatGPT 语音热引擎已就绪", "收到同 PID PONG");
    }
    const detail = "PING 验收失败：" + (ping.out.trim() || "未收到 PONG");
    if (isShellDaemon(pid)) {
        return reportRecovery("SHELL_FALLBACK_RUNNING", pid, "ChatGPT 语音守护以 Shell 降级运行", detail);
    }
    return reportRecovery("START_FAILED", pid, "ChatGPT 语音守护验收失败", detail);
}

(function main() {
    const startedAt = Date.now();
    let sentCount = 0;
    let lastBroadcastAt = 0;

    if (isShizukuReady()) {
        ensureDaemonRunning();
        return;
    }

    toast("正在唤醒 Shizuku 并恢复 ChatGPT 语音热引擎...");
    while (Date.now() - startedAt < MAX_WAIT_MS) {
        const now = Date.now();
        if (sentCount < MAX_BROADCASTS && now - lastBroadcastAt >= BROADCAST_INTERVAL_MS) {
            triggerShizukuNextStart();
            sentCount++;
            lastBroadcastAt = now;
        }
        sleep(POLL_INTERVAL_MS);
        if (isShizukuReady()) {
            ensureDaemonRunning();
            return;
        }
    }

    toast("等待 Shizuku 超时，请连接 Wi-Fi 后打开 Shizuku 或再点一键恢复");
})();
