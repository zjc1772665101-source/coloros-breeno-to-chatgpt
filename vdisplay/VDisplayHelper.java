import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * VDisplayHelper — ColorOS 免 Root 锁屏虚拟屏语音助手（100% 开源可审计，运行于 shell uid 2000）
 *
 * 原理：
 *   1. 使用 com.android.shell (uid 2000) 原生合法权限 ADD_ALWAYS_UNLOCKED_DISPLAY / ADD_TRUSTED_DISPLAY，
 *      创建带 FLAG_ALWAYS_UNLOCKED | FLAG_OWN_DISPLAY_GROUP 的后台虚拟屏；
 *   2. 即使物理主屏锁屏/息屏，通过 IPowerManager.wakeUpWithDisplayId 仅唤醒虚拟屏显示组（主屏保持熄灭）；
 *   3. 在虚拟屏启动 com.openai.chatgpt/.MainActivity，并向虚拟屏注入右上角「开始语音对话」点击，
 *      继承主聊天的 6 极高（xhigh）思考强度直接建立语音通话；
 *   4. 通话期间静默监听 VoiceModeForegroundService，挂断或收到停止信号后自动销毁虚拟屏并退出（零后台耗电）。
 */
public class VDisplayHelper {
    private static final int FLAG_OWN_CONTENT_ONLY = 8;
    private static final int FLAG_SUPPORTS_TOUCH = 64;
    private static final int FLAG_ROTATES_WITH_CONTENT = 128;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 256;
    private static final int FLAG_TRUSTED = 1024;
    private static final int FLAG_OWN_DISPLAY_GROUP = 2048;
    private static final int FLAG_ALWAYS_UNLOCKED = 4096;
    private static final int FLAG_TOUCH_FEEDBACK_DISABLED = 8192;
    private static final int FLAG_OWN_FOCUS = 16384;
    private static final int FLAG_STEAL_TOP_FOCUS_DISABLED = 65536;

    private static final int SOURCE_TOUCHSCREEN = 0x00001002;
    private static final int ACTION_DOWN = 0;
    private static final int ACTION_UP = 1;
    private static final int INJECT_MODE_WAIT_FOR_FINISH = 2;

    private static volatile boolean sStopRequested = false;

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: VDisplayHelper <probe|run> [w h dpi tapX tapY idFile stopFile]");
            System.exit(2);
        }
        String mode = args[0];
        if ("probe".equals(mode)) {
            runProbe();
            return;
        }
        if ("run".equals(mode)) {
            int w = args.length > 1 ? Integer.parseInt(args[1]) : 1240;
            int h = args.length > 2 ? Integer.parseInt(args[2]) : 2772;
            int dpi = args.length > 3 ? Integer.parseInt(args[3]) : 560;
            int tapX = args.length > 4 ? Integer.parseInt(args[4]) : Math.round(w * 0.898f);
            int tapY = args.length > 5 ? Integer.parseInt(args[5]) : Math.round(h * 0.0433f);
            String idFile = args.length > 6 ? args[6] : "/data/local/tmp/breeno2chatgpt.vdisp.id";
            String stopFile = args.length > 7 ? args[7] : "/data/local/tmp/breeno2chatgpt.vdisp.stop";
            runSession(w, h, dpi, tapX, tapY, idFile, stopFile);
            return;
        }
        System.err.println("Unknown mode: " + mode);
        System.exit(2);
    }

    private static void log(String msg) {
        System.out.println("[VDisplayHelper] " + msg);
        System.out.flush();
    }

    private static Object getIDisplayManager() throws Exception {
        Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
        Object dmg = dmgCls.getMethod("getInstance").invoke(null);
        Field f = dmgCls.getDeclaredField("mDm");
        f.setAccessible(true);
        return f.get(dmg);
    }

    private static Object getIPowerManager() throws Exception {
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, "power");
        Class<?> stubCls = Class.forName("android.os.IPowerManager$Stub");
        return stubCls.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
    }

    private static Object createCallback() throws Exception {
        Class<?> cbCls = Class.forName("android.hardware.display.DisplayManagerGlobal$VirtualDisplayCallback");
        Constructor<?>[] ctors = cbCls.getDeclaredConstructors();
        for (Constructor<?> c : ctors) {
            c.setAccessible(true);
            Class<?>[] pt = c.getParameterTypes();
            if (pt.length == 2) {
                return c.newInstance(null, null);
            }
            if (pt.length == 1) {
                return c.newInstance((Object) null);
            }
        }
        throw new IllegalStateException("No suitable VirtualDisplayCallback constructor found");
    }

    private static Object createImageReader(int w, int h) throws Exception {
        Class<?> irCls = Class.forName("android.media.ImageReader");
        // PixelFormat.RGBA_8888 == 1
        return irCls.getMethod("newInstance", int.class, int.class, int.class, int.class)
                .invoke(null, w, h, 1, 2);
    }

    private static Object getSurface(Object imageReader) throws Exception {
        return imageReader.getClass().getMethod("getSurface").invoke(imageReader);
    }

    private static void closeImageReader(Object imageReader) {
        if (imageReader == null) return;
        try {
            imageReader.getClass().getMethod("close").invoke(imageReader);
        } catch (Throwable ignored) {}
    }

    private static long uptimeMillis() throws Exception {
        Class<?> sc = Class.forName("android.os.SystemClock");
        return (Long) sc.getMethod("uptimeMillis").invoke(null);
    }

    private static int createVirtualDisplay(Object idm, Object cb, Object surface, int w, int h, int dpi) throws Exception {
        int flags = FLAG_OWN_CONTENT_ONLY
                | FLAG_SUPPORTS_TOUCH
                | FLAG_ROTATES_WITH_CONTENT
                | FLAG_DESTROY_CONTENT_ON_REMOVAL
                | FLAG_TRUSTED
                | FLAG_OWN_DISPLAY_GROUP
                | FLAG_ALWAYS_UNLOCKED
                | FLAG_TOUCH_FEEDBACK_DISABLED
                | FLAG_OWN_FOCUS
                | FLAG_STEAL_TOP_FOCUS_DISABLED;

        Class<?> builderCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Constructor<?> ctor = builderCls.getConstructor(String.class, int.class, int.class, int.class);
        Object builder = ctor.newInstance("breeno2chatgpt-voice", w, h, dpi);
        builderCls.getMethod("setFlags", int.class).invoke(builder, flags);
        builderCls.getMethod("setSurface", Class.forName("android.view.Surface")).invoke(builder, surface);
        Object config = builderCls.getMethod("build").invoke(builder);

        Class<?> vdcCls = Class.forName("android.hardware.display.VirtualDisplayConfig");
        Class<?> ivdcCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        Class<?> impCls = Class.forName("android.media.projection.IMediaProjection");
        Method m = idm.getClass().getMethod("createVirtualDisplay", vdcCls, ivdcCls, impCls, String.class);
        return (Integer) m.invoke(idm, config, cb, null, "com.android.shell");
    }

    private static void releaseVirtualDisplay(Object idm, Object cb) {
        if (idm == null || cb == null) return;
        try {
            Class<?> ivdcCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
            idm.getClass().getMethod("releaseVirtualDisplay", ivdcCls).invoke(idm, cb);
        } catch (Throwable ignored) {}
    }

    private static void wakeVirtualDisplay(Object pm, int displayId) {
        try {
            long now = uptimeMillis();
            // WAKE_REASON_APPLICATION = 2
            Method m = pm.getClass().getMethod("wakeUpWithDisplayId",
                    long.class, int.class, String.class, String.class, int.class);
            m.invoke(pm, now, 2, "breeno2chatgpt:vscreen", "com.android.shell", displayId);
        } catch (Throwable t) {
            log("wakeUpWithDisplayId warning: " + t);
        }
    }

    private static boolean injectTap(int displayId, float x, float y) {
        try {
            Class<?> meCls = Class.forName("android.view.MotionEvent");
            Class<?> ppCls = Class.forName("android.view.MotionEvent$PointerProperties");
            Class<?> pcCls = Class.forName("android.view.MotionEvent$PointerCoords");

            Object pp = ppCls.getDeclaredConstructor().newInstance();
            ppCls.getField("id").setInt(pp, 0);
            ppCls.getField("toolType").setInt(pp, 1); // TOOL_TYPE_FINGER
            Object ppArr = java.lang.reflect.Array.newInstance(ppCls, 1);
            java.lang.reflect.Array.set(ppArr, 0, pp);

            Object pc = pcCls.getDeclaredConstructor().newInstance();
            pcCls.getField("x").setFloat(pc, x);
            pcCls.getField("y").setFloat(pc, y);
            pcCls.getField("pressure").setFloat(pc, 1.0f);
            pcCls.getField("size").setFloat(pc, 1.0f);
            Object pcArr = java.lang.reflect.Array.newInstance(pcCls, 1);
            java.lang.reflect.Array.set(pcArr, 0, pc);

            Method obtain = meCls.getMethod("obtain",
                    long.class, long.class, int.class, int.class,
                    ppArr.getClass(), pcArr.getClass(),
                    int.class, int.class, float.class, float.class,
                    int.class, int.class, int.class, int.class);
            Method setDisplayId = meCls.getMethod("setDisplayId", int.class);
            Method recycle = meCls.getMethod("recycle");

            Class<?> imgCls = Class.forName("android.hardware.input.InputManagerGlobal");
            Object img = imgCls.getMethod("getInstance").invoke(null);
            Method inject = imgCls.getMethod("injectInputEvent", Class.forName("android.view.InputEvent"), int.class);

            long downTime = uptimeMillis();
            Object down = obtain.invoke(null, downTime, downTime, ACTION_DOWN, 1, ppArr, pcArr,
                    0, 0, 1.0f, 1.0f, 0, 0, SOURCE_TOUCHSCREEN, 0);
            setDisplayId.invoke(down, displayId);
            boolean ok1 = (Boolean) inject.invoke(img, down, INJECT_MODE_WAIT_FOR_FINISH);
            recycle.invoke(down);

            Thread.sleep(50);

            long upTime = uptimeMillis();
            Object up = obtain.invoke(null, downTime, upTime, ACTION_UP, 1, ppArr, pcArr,
                    0, 0, 1.0f, 1.0f, 0, 0, SOURCE_TOUCHSCREEN, 0);
            setDisplayId.invoke(up, displayId);
            boolean ok2 = (Boolean) inject.invoke(img, up, INJECT_MODE_WAIT_FOR_FINISH);
            recycle.invoke(up);
            if (ok1 && ok2) {
                return true;
            }
        } catch (Throwable t) {
            log("injectTap native warning: " + t);
        }
        // 回退系统标准 input 命令
        String out = execOut("input", "-d", String.valueOf(displayId), "tap",
                String.valueOf(Math.round(x)), String.valueOf(Math.round(y)));
        return out.trim().isEmpty();
    }

    private static String execOut(String... cmd) {
        StringBuilder sb = new StringBuilder();
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    private static boolean isVoiceServiceActive() {
        String out = execOut("dumpsys", "-t", "1", "activity", "services", "com.openai.chatgpt");
        return out.contains("VoiceModeForegroundService");
    }

    private static boolean isChatGptFocusedOnDisplay(int displayId) {
        String out = execOut("dumpsys", "-t", "1", "window", "displays");
        String targetHdr = "mDisplayId=" + displayId;
        boolean inTarget = false;
        for (String line : out.split("\n")) {
            if (line.contains("Display: mDisplayId=")) {
                inTarget = line.contains(targetHdr + " ") || line.endsWith(targetHdr);
            } else if (inTarget && line.contains("mCurrentFocus=") && line.contains("com.openai.chatgpt/")) {
                return true;
            }
        }
        return false;
    }

    private static void writeText(String path, String content) {
        try (FileOutputStream fos = new FileOutputStream(path)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    private static void runProbe() {
        Object idm = null;
        Object cb = null;
        Object ir = null;
        try {
            idm = getIDisplayManager();
            Object pm = getIPowerManager();
            cb = createCallback();
            ir = createImageReader(1240, 2772);
            int vid = createVirtualDisplay(idm, cb, getSurface(ir), 1240, 2772, 560);
            log("PROBE_CREATED displayId=" + vid);
            Thread.sleep(350);
            wakeVirtualDisplay(pm, vid);
            boolean tapped = injectTap(vid, 620f, 1386f);
            log("PROBE_TAP_OK=" + tapped);
            Thread.sleep(200);
            log("PROBE_PASS");
        } catch (Throwable t) {
            t.printStackTrace();
            System.exit(1);
        } finally {
            releaseVirtualDisplay(idm, cb);
            closeImageReader(ir);
        }
    }

    private static void runSession(int w, int h, int dpi, int tapX, int tapY, String idFile, String stopFile) {
        final File stopMarker = new File(stopFile);
        if (stopMarker.exists()) {
            stopMarker.delete();
        }
        final Object[] cleanupRef = new Object[3]; // [idm, cb, ir]
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            releaseVirtualDisplay(cleanupRef[0], cleanupRef[1]);
            closeImageReader(cleanupRef[2]);
            new File(idFile).delete();
        }));

        Object idm = null;
        Object cb = null;
        Object ir = null;
        try {
            idm = getIDisplayManager();
            Object pm = getIPowerManager();
            cb = createCallback();
            ir = createImageReader(w, h);
            cleanupRef[0] = idm;
            cleanupRef[1] = cb;
            cleanupRef[2] = ir;

            int vid = createVirtualDisplay(idm, cb, getSurface(ir), w, h, dpi);
            if (vid <= 0) {
                log("CREATE_FAILED vid=" + vid);
                System.exit(1);
            }
            writeText(idFile, vid + "\n");
            log("CREATED displayId=" + vid + " (" + w + "x" + h + "@" + dpi + ")");

            wakeVirtualDisplay(pm, vid);
            // 确保 ChatGPT 未被静音
            execOut("cmd", "appops", "set", "com.openai.chatgpt", "PLAY_AUDIO", "allow");

            // 在虚拟屏拉起 ChatGPT 主页（保留用户主聊天已选好的 6 极高）
            execOut("am", "start", "--display", String.valueOf(vid), "-n", "com.openai.chatgpt/.MainActivity");

            // 等待 ChatGPT 聚焦到虚拟屏（最多 5 秒）
            long focusDeadline = System.currentTimeMillis() + 5000L;
            boolean focused = false;
            while (!sStopRequested && !stopMarker.exists() && System.currentTimeMillis() < focusDeadline) {
                if (isChatGptFocusedOnDisplay(vid)) {
                    focused = true;
                    break;
                }
                Thread.sleep(120);
            }
            log("FOCUSED=" + focused);

            // 若本来语音未活跃，等待首帧渲染后注入点击右上角「开始语音对话」
            if (!isVoiceServiceActive() && !sStopRequested && !stopMarker.exists()) {
                Thread.sleep(850);
                wakeVirtualDisplay(pm, vid);
                boolean tap1 = injectTap(vid, (float) tapX, (float) tapY);
                log("TAP1 (" + tapX + "," + tapY + ") ok=" + tap1);

                // 等待 VoiceModeForegroundService 拉起；若首帧偏慢，在 1.6s 与 3.6s 自动补点容错
                long startWait = System.currentTimeMillis();
                int retryCount = 0;
                while (!sStopRequested && !stopMarker.exists() && System.currentTimeMillis() - startWait < 12000L) {
                    if (isVoiceServiceActive()) {
                        break;
                    }
                    long elapsed = System.currentTimeMillis() - startWait;
                    if ((retryCount == 0 && elapsed >= 1600L) || (retryCount == 1 && elapsed >= 3600L)) {
                        retryCount++;
                        wakeVirtualDisplay(pm, vid);
                        boolean tapRetry = injectTap(vid, (float) tapX, (float) tapY);
                        log("TAP_RETRY#" + retryCount + " (" + tapX + "," + tapY + ") ok=" + tapRetry);
                    }
                    Thread.sleep(200);
                }
            }

            boolean voiceActive = isVoiceServiceActive();
            log("VOICE_ACTIVE=" + voiceActive);
            if (!voiceActive) {
                log("VOICE_NOT_STARTED_EXIT");
                return;
            }

            // 语音通话保活守卫：通话存在期间托住虚拟屏，用户挂断或收到 stopFile 后自动销毁释放
            int inactiveStreak = 0;
            while (!sStopRequested) {
                if (stopMarker.exists()) {
                    log("STOP_SIGNAL_RECEIVED");
                    wakeVirtualDisplay(pm, vid);
                    // 尝试点右下角「结束」按钮优雅挂断，再兜底停服务
                    injectTap(vid, Math.round(w * 0.876f), Math.round(h * 0.889f));
                    Thread.sleep(350);
                    if (isVoiceServiceActive()) {
                        execOut("am", "stopservice", "com.openai.chatgpt/com.openai.voice.webrtc.VoiceModeForegroundService");
                    }
                    stopMarker.delete();
                    break;
                }
                if (isVoiceServiceActive()) {
                    inactiveStreak = 0;
                } else {
                    inactiveStreak++;
                    if (inactiveStreak >= 2) {
                        log("VOICE_ENDED_CLEANUP");
                        break;
                    }
                }
                Thread.sleep(2000);
            }
        } catch (Throwable t) {
            t.printStackTrace();
        } finally {
            releaseVirtualDisplay(idm, cb);
            closeImageReader(ir);
            new File(idFile).delete();
            log("RELEASED");
        }
    }
}
