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
    return probe.ok && /\b(?:0|2000)\b/.test(probe.out);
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

function ensureDaemonRunning() {
    const st = execShizukuCmd("sh " + BOOT_SCRIPT + " status");
    if (st.ok && /^STATUS=RUNNING\b/m.test(st.out)) {
        const pidMatch = st.out.match(/^STATUS=RUNNING[^\r\n]*\bpid=(\d+)/m);
        toast("ChatGPT 语音热引擎已在运行" + (pidMatch ? "（PID " + pidMatch[1] + "）" : ""));
        return true;
    }
    const startRes = execShizukuCmd("sh " + BOOT_SCRIPT + " start");
    if (startRes.ok && /^STARTED \(pid=\d+,/m.test(startRes.out)) {
        const pidMatch = startRes.out.match(/^STARTED \(pid=(\d+),/m);
        toast("ChatGPT 语音热引擎已自动启动" + (pidMatch ? "（PID " + pidMatch[1] + "）" : ""));
        return true;
    }
    toast("启动失败：" + (startRes.out || "未收到 STARTED 回执"));
    return false;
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
