import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * VDisplayHelper — ColorOS 免 Root 极速语音引擎（100% 开源可审计，运行于 shell uid 2000）
 *
 * 核心能力（单 dex、零外部依赖、跳过 waitForIdle）：
 *   1. 110ms UiAutomation 实时控件树引擎（FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES=1，
 *      不干扰李跳跳/Mika，语音球 120fps 动画下永不卡死，同时支持主屏 display 0 与后台虚拟屏）；
 *   2. app_xhigh   : 亮屏强制打开全新空白对话（https://chatgpt.com/），实时定位「开始语音对话」秒进 6 极高，
 *                    进语音后自动校验底部强度，非极高则毫秒级补切；
 *   3. voice_xhigh : 亮屏秒开 https://chatgpt.com/voice，实时定位底部「调整强度」→ 点开滑块 →
 *                    按真实滑块 Rect 精准切至第 4 格并回读文字确认「6 极高」（读到 Pro 自动左移，绝不误选 Pro）；
 *   4. vscreen     : 锁屏/息屏免解锁后台虚拟屏，强制新建空白对话 → 实时定位进入语音 → 校验/补切至 6 极高 →
 *                    通话保活并在挂断或收到停止信号后自动销毁虚拟屏（待机 0 耗电）。
 */
public class VDisplayHelper {
    private static final int FLAG_PUBLIC = 1;
    private static final int FLAG_OWN_CONTENT_ONLY = 8;
    private static final int FLAG_SUPPORTS_TOUCH = 64;
    private static final int FLAG_ROTATES_WITH_CONTENT = 128;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 256;
    private static final int FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 512;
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

    private static final String CHATGPT_PKG = "com.openai.chatgpt";
    private static final String NEW_CHAT_URL = "https://chatgpt.com/";
    private static final String VOICE_URL = "https://chatgpt.com/voice";

    private static volatile boolean sStopRequested = false;

    static final class Box {
        final int left, top, right, bottom;
        Box(int l, int t, int r, int b) { left = l; top = t; right = r; bottom = b; }
        int width() { return right - left; }
        int height() { return bottom - top; }
        int cx() { return (left + right) / 2; }
        int cy() { return (top + bottom) / 2; }
        boolean valid() { return right > left && bottom > top; }
    }

    static final class UiSnapshot {
        Box startBtn;
        Box newChatBtn;
        Box effortBtn;
        String effortLevel = "unknown";
        Box sliderBar;
        Box closeBtn;
        Box endBtn;
        String sliderLabelLevel = "";
        int chatGptNodeCount = 0;
        boolean inExistingChat = false;
    }

    static final class UiaSession {
        Object handlerThread;
        Object uia;
        Method mGetWindowsOnAllDisplays;
        Method mGetRootInActiveWindow;
        Method mWinGetRoot;
        Method mGetPkg;
        Method mGetDesc;
        Method mGetText;
        Method mIsEnabled;
        Method mGetChildCount;
        Method mGetChild;
        Method mGetBounds;
        Constructor<?> rectCtor;
        Field fLeft, fTop, fRight, fBottom;

        static UiaSession connect() throws Exception {
            UiaSession s = new UiaSession();
            try {
                Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
            } catch (Throwable ignored) {}

            Class<?> htCls = Class.forName("android.os.HandlerThread");
            s.handlerThread = htCls.getConstructor(String.class).newInstance("b2c-uia");
            htCls.getMethod("start").invoke(s.handlerThread);
            Object looper = htCls.getMethod("getLooper").invoke(s.handlerThread);

            Object conn = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
            Class<?> uiaCls = Class.forName("android.app.UiAutomation");
            for (Constructor<?> c : uiaCls.getDeclaredConstructors()) {
                c.setAccessible(true);
                Class<?>[] pt = c.getParameterTypes();
                if (pt.length == 2 && "android.os.Looper".equals(pt[0].getName())) {
                    s.uia = c.newInstance(looper, conn);
                    break;
                }
            }
            if (s.uia == null) throw new IllegalStateException("UiAutomation constructor not found");

            // FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1，不干扰已有无障碍服务
            try {
                uiaCls.getMethod("connect", int.class).invoke(s.uia, 1);
            } catch (NoSuchMethodException e) {
                uiaCls.getMethod("connect").invoke(s.uia);
            }
            Object info = uiaCls.getMethod("getServiceInfo").invoke(s.uia);
            if (info != null) {
                Field fl = info.getClass().getField("flags");
                // FLAG_RETRIEVE_INTERACTIVE_WINDOWS(64) | FLAG_INCLUDE_NOT_IMPORTANT_VIEWS(2)
                fl.setInt(info, fl.getInt(info) | 64 | 2);
                uiaCls.getMethod("setServiceInfo", info.getClass()).invoke(s.uia, info);
            }

            s.mGetWindowsOnAllDisplays = uiaCls.getMethod("getWindowsOnAllDisplays");
            s.mGetRootInActiveWindow = uiaCls.getMethod("getRootInActiveWindow");
            Class<?> winCls = Class.forName("android.view.accessibility.AccessibilityWindowInfo");
            s.mWinGetRoot = winCls.getMethod("getRoot");
            Class<?> nodeCls = Class.forName("android.view.accessibility.AccessibilityNodeInfo");
            s.mGetPkg = nodeCls.getMethod("getPackageName");
            s.mGetDesc = nodeCls.getMethod("getContentDescription");
            s.mGetText = nodeCls.getMethod("getText");
            s.mIsEnabled = nodeCls.getMethod("isEnabled");
            s.mGetChildCount = nodeCls.getMethod("getChildCount");
            s.mGetChild = nodeCls.getMethod("getChild", int.class);
            Class<?> rectCls = Class.forName("android.graphics.Rect");
            s.mGetBounds = nodeCls.getMethod("getBoundsInScreen", rectCls);
            s.rectCtor = rectCls.getConstructor();
            s.fLeft = rectCls.getField("left");
            s.fTop = rectCls.getField("top");
            s.fRight = rectCls.getField("right");
            s.fBottom = rectCls.getField("bottom");
            return s;
        }

        void close() {
            if (uia != null) {
                try { uia.getClass().getMethod("disconnect").invoke(uia); } catch (Throwable ignored) {}
                uia = null;
            }
            if (handlerThread != null) {
                try { handlerThread.getClass().getMethod("quitSafely").invoke(handlerThread); } catch (Throwable ignored) {}
                handlerThread = null;
            }
        }

        UiSnapshot snapshot(int displayId) {
            UiSnapshot snap = new UiSnapshot();
            List<Box> labelBoxes = new ArrayList<>();
            List<String> labelLevels = new ArrayList<>();
            try {
                Object allWin = mGetWindowsOnAllDisplays.invoke(uia);
                Object winsObj = allWin.getClass().getMethod("get", int.class).invoke(allWin, displayId);
                if (winsObj instanceof List) {
                    List<?> wins = (List<?>) winsObj;
                    for (Object w : wins) {
                        Object root = mWinGetRoot.invoke(w);
                        if (root != null) {
                            walkNode(root, snap, labelBoxes, labelLevels);
                        }
                    }
                } else if (displayId == 0) {
                    Object root = mGetRootInActiveWindow.invoke(uia);
                    if (root != null) {
                        walkNode(root, snap, labelBoxes, labelLevels);
                    }
                }
                if (snap.sliderBar != null && snap.sliderBar.valid()) {
                    int maxGap = Math.max(snap.sliderBar.height() * 4, 420);
                    String found = "";
                    for (int i = 0; i < labelBoxes.size(); i++) {
                        Box lb = labelBoxes.get(i);
                        int gap = snap.sliderBar.top - lb.bottom;
                        if (gap >= -30 && gap <= maxGap) {
                            found = labelLevels.get(i);
                        }
                    }
                    snap.sliderLabelLevel = found;
                }
            } catch (Throwable ignored) {}
            return snap;
        }

        private void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels) throws Exception {
            if (node == null) return;
            CharSequence pkgCs = (CharSequence) mGetPkg.invoke(node);
            if (pkgCs != null && CHATGPT_PKG.equals(pkgCs.toString())) {
                snap.chatGptNodeCount++;
                boolean enabled = (Boolean) mIsEnabled.invoke(node);
                if (enabled) {
                    CharSequence descCs = (CharSequence) mGetDesc.invoke(node);
                    CharSequence txtCs = (CharSequence) mGetText.invoke(node);
                    String desc = descCs == null ? "" : descCs.toString().trim();
                    String txt = txtCs == null ? "" : txtCs.toString().trim();
                    if (!desc.isEmpty() || !txt.isEmpty()) {
                        Box box = readBox(node);
                        if (box.valid()) {
                            String dl = desc.toLowerCase(Locale.ROOT);
                            String tl = txt.toLowerCase(Locale.ROOT);
                            if (dl.startsWith("调整强度") || dl.startsWith("adjust effort") || dl.startsWith("effort")) {
                                snap.effortBtn = box;
                                snap.effortLevel = parseLevel(dl);
                            } else if (dl.equals("开始语音对话") || dl.equals("start voice")
                                    || dl.equals("start voice conversation") || dl.equals("start voice mode")
                                    || dl.equals("voice")) {
                                snap.startBtn = box;
                            } else if (dl.equals("新聊天") || dl.equals("新建聊天") || dl.equals("new chat")) {
                                snap.newChatBtn = box;
                            } else if (dl.startsWith("调整智能级别") || dl.startsWith("adjust intelligence")) {
                                snap.sliderBar = box;
                            } else if (dl.equals("关闭") || dl.equals("close")) {
                                snap.closeBtn = box;
                            } else if (dl.equals("结束") || dl.equals("end") || dl.equals("end voice") || dl.equals("end voice mode")) {
                                snap.endBtn = box;
                            } else if (dl.equals("编辑菜单") || dl.equals("edit menu")
                                    || dl.equals("朗读") || dl.equals("read aloud")
                                    || dl.equals("分享") || dl.equals("share")) {
                                snap.inExistingChat = true;
                            }
                            if (isSliderLabelText(tl)) {
                                labelBoxes.add(box);
                                labelLevels.add(parseLevel(tl));
                            }
                        }
                    }
                }
            }
            int childCount = (Integer) mGetChildCount.invoke(node);
            for (int i = 0; i < childCount; i++) {
                Object child = mGetChild.invoke(node, i);
                if (child != null) walkNode(child, snap, labelBoxes, labelLevels);
            }
        }

        private Box readBox(Object node) throws Exception {
            Object r = rectCtor.newInstance();
            mGetBounds.invoke(node, r);
            return new Box(fLeft.getInt(r), fTop.getInt(r), fRight.getInt(r), fBottom.getInt(r));
        }
    }

    private static String parseLevel(String s) {
        if (s == null || s.isEmpty()) return "unknown";
        String low = s.toLowerCase(Locale.ROOT).replace('\u00a0', ' ');
        if (low.matches(".*(^|[^a-z])pro([^a-z]|$).*")) return "pro";
        if (low.contains("极高") || low.contains("extra high") || low.contains("extra-high") || low.contains("xhigh")) {
            return "xhigh";
        }
        if (low.contains("即时") || low.contains("instant")
                || low.contains("低") || low.contains("low")
                || low.contains("中") || low.contains("medium") || low.contains("standard")
                || low.contains("高") || low.contains("high")) {
            return "lower";
        }
        return "unknown";
    }

    private static boolean isSliderLabelText(String s) {
        if (s == null || s.isEmpty() || s.length() > 28) return false;
        String clean = s.replace('\u00a0', ' ').trim();
        return clean.matches("^([0-9]+(\\.[0-9]+)?\\s*)?(极高|pro|即时|低|中|高|instant|low|medium|standard|high|extra[ -]+high|xhigh)$");
    }

    public static void main(String[] args) {
        if (args.length < 1) {
            System.err.println("Usage: VDisplayHelper <app_xhigh|voice_xhigh|vscreen|vscreen_test> [args...]");
            System.exit(2);
        }
        String cmd = args[0];
        if ("app_xhigh".equals(cmd)) {
            int rc = runMainDisplayFlow(true);
            System.exit(rc);
        } else if ("voice_xhigh".equals(cmd)) {
            int rc = runMainDisplayFlow(false);
            System.exit(rc);
        } else if ("vscreen".equals(cmd) || "vscreen_test".equals(cmd)) {
            boolean testOnly = "vscreen_test".equals(cmd);
            String subMode = args.length > 1 ? args[1] : "app_xhigh";
            int w = args.length > 2 ? Integer.parseInt(args[2]) : 1240;
            int h = args.length > 3 ? Integer.parseInt(args[3]) : 2772;
            int dpi = args.length > 4 ? Integer.parseInt(args[4]) : 560;
            String idFile = args.length > 5 ? args[5] : "/data/local/tmp/breeno2chatgpt.vdisp.id";
            String stopFile = args.length > 6 ? args[6] : "/data/local/tmp/breeno2chatgpt.vdisp.stop";
            int rc = runVscreenSession(subMode, w, h, dpi, idFile, stopFile, testOnly);
            System.exit(rc);
        } else {
            System.err.println("Unknown command: " + cmd);
            System.exit(2);
        }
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

    private static Object sCachedPm;
    private static Object sCachedWm;

    private static Object getIPowerManager() throws Exception {
        if (sCachedPm != null) return sCachedPm;
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, "power");
        Class<?> stubCls = Class.forName("android.os.IPowerManager$Stub");
        sCachedPm = stubCls.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        return sCachedPm;
    }

    private static Object getIWindowManager() throws Exception {
        if (sCachedWm != null) return sCachedWm;
        Class<?> smCls = Class.forName("android.os.ServiceManager");
        Object binder = smCls.getMethod("getService", String.class).invoke(null, "window");
        Class<?> stubCls = Class.forName("android.view.IWindowManager$Stub");
        sCachedWm = stubCls.getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        return sCachedWm;
    }

    private static Object createCallback() throws Exception {
        Class<?> cbCls = Class.forName("android.hardware.display.DisplayManagerGlobal$VirtualDisplayCallback");
        for (Constructor<?> c : cbCls.getDeclaredConstructors()) {
            c.setAccessible(true);
            int n = c.getParameterTypes().length;
            if (n == 2) return c.newInstance(null, null);
            if (n == 1) return c.newInstance((Object) null);
        }
        throw new IllegalStateException("No VirtualDisplayCallback constructor");
    }

    private static Object createImageReader(int w, int h) throws Exception {
        return Class.forName("android.media.ImageReader")
                .getMethod("newInstance", int.class, int.class, int.class, int.class)
                .invoke(null, w, h, 1, 2);
    }

    private static Object getSurface(Object ir) throws Exception {
        return ir.getClass().getMethod("getSurface").invoke(ir);
    }

    private static void closeImageReader(Object ir) {
        if (ir == null) return;
        try { ir.getClass().getMethod("close").invoke(ir); } catch (Throwable ignored) {}
    }

    private static long uptimeMillis() throws Exception {
        return (Long) Class.forName("android.os.SystemClock").getMethod("uptimeMillis").invoke(null);
    }

    private static int createVirtualDisplay(Object idm, Object cb, Object surface, int w, int h, int dpi) throws Exception {
        int flags = FLAG_PUBLIC
                | FLAG_OWN_CONTENT_ONLY
                | FLAG_SUPPORTS_TOUCH
                | FLAG_ROTATES_WITH_CONTENT
                | FLAG_DESTROY_CONTENT_ON_REMOVAL
                | FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS
                | FLAG_TRUSTED
                | FLAG_OWN_DISPLAY_GROUP
                | FLAG_ALWAYS_UNLOCKED
                | FLAG_TOUCH_FEEDBACK_DISABLED
                | FLAG_OWN_FOCUS
                | FLAG_STEAL_TOP_FOCUS_DISABLED;
        Class<?> bCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Object b = bCls.getConstructor(String.class, int.class, int.class, int.class)
                .newInstance("breeno2chatgpt-voice", w, h, dpi);
        bCls.getMethod("setFlags", int.class).invoke(b, flags);
        bCls.getMethod("setSurface", Class.forName("android.view.Surface")).invoke(b, surface);
        Object cfg = bCls.getMethod("build").invoke(b);
        return (Integer) idm.getClass().getMethod("createVirtualDisplay",
                Class.forName("android.hardware.display.VirtualDisplayConfig"),
                Class.forName("android.hardware.display.IVirtualDisplayCallback"),
                Class.forName("android.media.projection.IMediaProjection"),
                String.class).invoke(idm, cfg, cb, null, "com.android.shell");
    }

    private static void releaseVirtualDisplay(Object idm, Object cb) {
        if (idm == null || cb == null) return;
        try {
            idm.getClass().getMethod("releaseVirtualDisplay",
                    Class.forName("android.hardware.display.IVirtualDisplayCallback")).invoke(idm, cb);
        } catch (Throwable ignored) {}
    }

    private static void wakeVirtualDisplay(Object pm, int displayId) {
        if (displayId <= 0 || pm == null) return;
        try {
            pm.getClass().getMethod("wakeUpWithDisplayId",
                    long.class, int.class, String.class, String.class, int.class)
                    .invoke(pm, uptimeMillis(), 2, "breeno2chatgpt:vscreen", "com.android.shell", displayId);
        } catch (Throwable ignored) {}
    }

    private static boolean injectTap(int displayId, float x, float y) {
        try {
            Class<?> meCls = Class.forName("android.view.MotionEvent");
            Class<?> ppCls = Class.forName("android.view.MotionEvent$PointerProperties");
            Class<?> pcCls = Class.forName("android.view.MotionEvent$PointerCoords");

            Object pp = ppCls.getDeclaredConstructor().newInstance();
            ppCls.getField("id").setInt(pp, 0);
            ppCls.getField("toolType").setInt(pp, 1);
            Object ppArr = Array.newInstance(ppCls, 1);
            Array.set(ppArr, 0, pp);

            Object pc = pcCls.getDeclaredConstructor().newInstance();
            pcCls.getField("x").setFloat(pc, x);
            pcCls.getField("y").setFloat(pc, y);
            pcCls.getField("pressure").setFloat(pc, 1.0f);
            pcCls.getField("size").setFloat(pc, 1.0f);
            Object pcArr = Array.newInstance(pcCls, 1);
            Array.set(pcArr, 0, pc);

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

            Thread.sleep(45);

            long upTime = uptimeMillis();
            Object up = obtain.invoke(null, downTime, upTime, ACTION_UP, 1, ppArr, pcArr,
                    0, 0, 1.0f, 1.0f, 0, 0, SOURCE_TOUCHSCREEN, 0);
            setDisplayId.invoke(up, displayId);
            boolean ok2 = (Boolean) inject.invoke(img, up, INJECT_MODE_WAIT_FOR_FINISH);
            recycle.invoke(up);
            if (ok1 && ok2) return true;
        } catch (Throwable ignored) {}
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
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            p.waitFor();
        } catch (Throwable ignored) {}
        return sb.toString();
    }

    private static boolean isVoiceServiceActive() {
        return execOut("dumpsys", "-t", "1", "activity", "services", CHATGPT_PKG)
                .contains("VoiceModeForegroundService");
    }

    private static boolean isMainScreenUnlocked() {
        try {
            Object pm = getIPowerManager();
            Object wm = getIWindowManager();
            boolean interactive = (Boolean) pm.getClass().getMethod("isInteractive").invoke(pm);
            if (!interactive) return false;
            boolean keyguardLocked = (Boolean) wm.getClass().getMethod("isKeyguardLocked").invoke(wm);
            return !keyguardLocked;
        } catch (Throwable ignored) {}
        String p = execOut("dumpsys", "-t", "1", "power");
        if (!p.contains("mWakefulness=Awake") || p.contains("Display Power: state=OFF") || p.contains("Display Power: state=DOZE")) {
            return false;
        }
        String t = execOut("dumpsys", "-t", "1", "trust");
        boolean trustOk = false;
        for (String line : t.split("\n")) {
            if (line.contains("(current)") && (line.contains("deviceLocked=0") || line.contains("deviceLocked=false"))) {
                trustOk = true;
                break;
            }
        }
        if (!trustOk) return false;
        String w = execOut("dumpsys", "-t", "1", "window", "policy");
        if (w.contains("mKeyguardShowing=true") || w.contains("mShowingLockscreen=true")
                || w.contains("inputRestricted=true") || w.contains("showing=true")) {
            return false;
        }
        return w.contains("showing=false");
    }

    private static boolean isChatGptFocused(int displayId) {
        String out = execOut("dumpsys", "-t", "1", "window", "displays");
        String targetHdr = "mDisplayId=" + displayId;
        boolean inTarget = false;
        for (String line : out.split("\n")) {
            if (line.contains("Display: mDisplayId=")) {
                inTarget = line.contains(targetHdr + " ") || line.endsWith(targetHdr);
            } else if (inTarget && line.contains("mCurrentFocus=") && line.contains(CHATGPT_PKG + "/")) {
                return true;
            }
        }
        return false;
    }

    private static boolean safeTap(int displayId, Object pm, float x, float y) {
        if (sStopRequested) return false;
        if (displayId == 0) {
            if (!isMainScreenUnlocked()) return false;
        } else {
            wakeVirtualDisplay(pm, displayId);
        }
        return injectTap(displayId, x, y);
    }

    private static void writeText(String path, String content) {
        try (FileOutputStream fos = new FileOutputStream(path)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {}
    }

    /**
     * 核心 110ms 闭环切档：在指定 displayId 上确认并切至 6 极高（绝不误选 Pro）
     */
    private static boolean ensureVoiceEffortXhigh(UiaSession uia, int displayId, Object pm, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        UiSnapshot snap = null;
        while (!sStopRequested && System.currentTimeMillis() < deadline) {
            snap = uia.snapshot(displayId);
            if (snap.effortBtn != null || snap.sliderBar != null) break;
            Thread.sleep(140);
        }
        if (snap == null || (snap.effortBtn == null && snap.sliderBar == null)) {
            log("EFFORT_NOT_FOUND display=" + displayId);
            return false;
        }

        if (snap.sliderBar == null && "xhigh".equals(snap.effortLevel)) {
            log("EFFORT_ALREADY_XHIGH display=" + displayId);
            return true;
        }

        // 最多 2 轮开滑块闭环调整
        for (int round = 0; round < 2 && !sStopRequested; round++) {
            if (snap.sliderBar == null) {
                log("OPEN_SLIDER display=" + displayId + " cur=" + snap.effortLevel
                        + " btn=(" + snap.effortBtn.cx() + "," + snap.effortBtn.cy() + ")");
                if (!safeTap(displayId, pm, snap.effortBtn.cx(), snap.effortBtn.cy())) return false;
                long sliderDeadline = System.currentTimeMillis() + 2600L;
                while (!sStopRequested && System.currentTimeMillis() < sliderDeadline) {
                    Thread.sleep(110);
                    snap = uia.snapshot(displayId);
                    if (snap.sliderBar != null && snap.sliderBar.valid()) break;
                }
                if (snap.sliderBar == null || !snap.sliderBar.valid()) {
                    log("SLIDER_OPEN_TIMEOUT round=" + round);
                    snap = uia.snapshot(displayId);
                    if (snap.effortBtn != null && "xhigh".equals(snap.effortLevel)) return true;
                    continue;
                }
            }

            // 按真实滑块 Rect 精准定位第 4 格（725‰ 对应 5 格滑块第 4 格 6 极高，绝不越界到 Pro）
            int permille = 725;
            if ("pro".equals(snap.sliderLabelLevel)) permille = 675;
            for (int step = 0; step < 4 && !sStopRequested; step++) {
                if ("xhigh".equals(snap.sliderLabelLevel)) break;
                Box sb = snap.sliderBar;
                int tx = Math.round(sb.left + sb.width() * (permille / 1000.0f));
                int ty = sb.cy();
                log("SLIDER_TAP step=" + step + " permille=" + permille + " pt=(" + tx + "," + ty + ") label=" + snap.sliderLabelLevel);
                if (!safeTap(displayId, pm, tx, ty)) return false;

                long lblDeadline = System.currentTimeMillis() + 1400L;
                String newLvl = "";
                while (!sStopRequested && System.currentTimeMillis() < lblDeadline) {
                    Thread.sleep(110);
                    snap = uia.snapshot(displayId);
                    if (snap.sliderBar == null) {
                        // 滑块已自动收起，直接检查常驻底部 effort 按钮
                        if (snap.effortBtn != null && "xhigh".equals(snap.effortLevel)) {
                            log("EFFORT_CONFIRMED_XHIGH_AUTO_CLOSE display=" + displayId);
                            return true;
                        }
                        break;
                    }
                    newLvl = snap.sliderLabelLevel;
                    if ("xhigh".equals(newLvl) || "pro".equals(newLvl)) break;
                }
                if (snap.sliderBar == null) break;
                if ("xhigh".equals(snap.sliderLabelLevel)) break;
                if ("pro".equals(snap.sliderLabelLevel)) {
                    log("SLIDER_READ_PRO_STEP_LEFT");
                    permille -= 50;
                    if (permille < 575) return false;
                } else {
                    permille += 40;
                    if (permille > 775) permille = 745;
                }
            }

            // 仅确认命中 xhigh 后才收起滑块
            if (snap.sliderBar != null && "xhigh".equals(snap.sliderLabelLevel)) {
                if (snap.closeBtn != null && snap.closeBtn.valid()) {
                    safeTap(displayId, pm, snap.closeBtn.cx(), snap.closeBtn.cy());
                } else {
                    int aboveY = Math.max(200, snap.sliderBar.top - snap.sliderBar.height() * 2);
                    safeTap(displayId, pm, snap.sliderBar.cx(), aboveY);
                }
                long verifyDeadline = System.currentTimeMillis() + 2000L;
                while (!sStopRequested && System.currentTimeMillis() < verifyDeadline) {
                    Thread.sleep(120);
                    snap = uia.snapshot(displayId);
                    if (snap.sliderBar == null && snap.effortBtn != null) {
                        if ("xhigh".equals(snap.effortLevel)) {
                            log("EFFORT_SWITCHED_XHIGH display=" + displayId);
                            return true;
                        }
                        break;
                    }
                }
            } else if (snap.sliderBar == null && snap.effortBtn != null && "xhigh".equals(snap.effortLevel)) {
                log("EFFORT_CONFIRMED_XHIGH display=" + displayId);
                return true;
            }
        }
        return false;
    }

    /**
     * 强制进入全新空白对话并点进语音（app_xhigh），保证全新上下文且不因旧会话按钮漂移点偏
     */
    private static boolean enterFreshChatVoice(UiaSession uia, int displayId, Object pm, long timeoutMs) throws Exception {
        // 用官方 https://chatgpt.com/ 强制切回全新空白对话页
        if (displayId == 0) {
            execOut("am", "start", "-a", "android.intent.action.VIEW", "-d", NEW_CHAT_URL, CHATGPT_PKG);
        } else {
            execOut("am", "start", "--display", String.valueOf(displayId),
                    "-a", "android.intent.action.VIEW", "-d", NEW_CHAT_URL, CHATGPT_PKG);
        }

        long startMs = System.currentTimeMillis();
        long deadline = startMs + timeoutMs;
        boolean clickedNewChat = false;
        boolean clickedStart = false;
        long lastStartTapMs = 0;

        while (!sStopRequested && System.currentTimeMillis() < deadline) {
            UiSnapshot snap = uia.snapshot(displayId);
            // 已经进入语音界面（看到底部调整强度按钮）
            if (snap.effortBtn != null || snap.sliderBar != null) {
                return true;
            }
            // 防串旧上下文：若刚发完 https://chatgpt.com/ 仍停留在旧会话页面（可见编辑菜单/朗读/分享），
            // 在前 1.8s 内耐心等跳转完成，绝不抢点旧会话里的语音按钮
            long elapsed = System.currentTimeMillis() - startMs;
            if (snap.inExistingChat && elapsed < 1800L) {
                if (!clickedNewChat && snap.newChatBtn != null && elapsed >= 600L) {
                    log("TAP_NEW_CHAT display=" + displayId + " pt=(" + snap.newChatBtn.cx() + "," + snap.newChatBtn.cy() + ")");
                    if (safeTap(displayId, pm, snap.newChatBtn.cx(), snap.newChatBtn.cy())) {
                        clickedNewChat = true;
                        Thread.sleep(200);
                        continue;
                    }
                }
                Thread.sleep(110);
                continue;
            }
            // 精准点击实时定位到的「开始语音对话」按钮（无论它在 952 还是 1114！）
            if (snap.startBtn != null) {
                long now = System.currentTimeMillis();
                if (!clickedStart || (now - lastStartTapMs >= 1500L)) {
                    log("TAP_START_VOICE display=" + displayId + " pt=(" + snap.startBtn.cx() + "," + snap.startBtn.cy() + ")"
                            + (snap.inExistingChat ? " (fallback_old)" : " (fresh)"));
                    if (safeTap(displayId, pm, snap.startBtn.cx(), snap.startBtn.cy())) {
                        clickedStart = true;
                        lastStartTapMs = now;
                        Thread.sleep(220);
                        continue;
                    }
                }
            }
            Thread.sleep(110);
        }
        return false;
    }

    private static int runMainDisplayFlow(boolean appMode) {
        if (appMode && !isMainScreenUnlocked()) {
            log("MAIN_LOCKED_FALLBACK_VOICE");
            execOut("am", "start", "-a", "android.intent.action.VIEW", "-d", VOICE_URL, CHATGPT_PKG);
            return 0;
        }
        UiaSession uia = null;
        try {
            uia = UiaSession.connect();
            if (appMode) {
                if (!enterFreshChatVoice(uia, 0, null, 8000L)) {
                    log("APP_XHIGH_ENTER_TIMEOUT");
                    return 1;
                }
                return ensureVoiceEffortXhigh(uia, 0, null, 8000L) ? 0 : 1;
            } else {
                execOut("am", "start", "-a", "android.intent.action.VIEW", "-d", VOICE_URL, CHATGPT_PKG);
                if (!isMainScreenUnlocked()) {
                    log("VOICE_LOCKED_SKIP_TAP");
                    return 0;
                }
                return ensureVoiceEffortXhigh(uia, 0, null, 10000L) ? 0 : 1;
            }
        } catch (Throwable t) {
            log("MAIN_FLOW_ERROR: " + t);
            return 1;
        } finally {
            if (uia != null) uia.close();
        }
    }

    private static int runVscreenSession(String subMode, int w, int h, int dpi, String idFile, String stopFile, boolean testOnly) {
        final File stopMarker = new File(stopFile);
        if (stopMarker.exists()) stopMarker.delete();

        final Object[] cleanupRef = new Object[4]; // [idm, cb, ir, uia]
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            if (cleanupRef[3] instanceof UiaSession) ((UiaSession) cleanupRef[3]).close();
            releaseVirtualDisplay(cleanupRef[0], cleanupRef[1]);
            closeImageReader(cleanupRef[2]);
            new File(idFile).delete();
        }));

        Object idm = null, cb = null, ir = null;
        UiaSession uia = null;
        try {
            idm = getIDisplayManager();
            Object pm = getIPowerManager();
            cb = createCallback();
            ir = createImageReader(w, h);
            cleanupRef[0] = idm; cleanupRef[1] = cb; cleanupRef[2] = ir;

            int vid = createVirtualDisplay(idm, cb, getSurface(ir), w, h, dpi);
            if (vid <= 0) {
                log("CREATE_FAILED vid=" + vid);
                return 1;
            }
            writeText(idFile, vid + "\n");
            log("CREATED displayId=" + vid + " mode=" + subMode + " (" + w + "x" + h + "@" + dpi + ")");

            wakeVirtualDisplay(pm, vid);
            execOut("cmd", "appops", "set", CHATGPT_PKG, "PLAY_AUDIO", "allow");

            uia = UiaSession.connect();
            cleanupRef[3] = uia;

            boolean xhighOk;
            if ("voice_xhigh".equals(subMode)) {
                execOut("am", "start", "--display", String.valueOf(vid),
                        "-a", "android.intent.action.VIEW", "-d", VOICE_URL, CHATGPT_PKG);
                xhighOk = ensureVoiceEffortXhigh(uia, vid, pm, 11000L);
            } else {
                boolean entered = enterFreshChatVoice(uia, vid, pm, 9000L);
                log("ENTERED_VOICE=" + entered);
                xhighOk = entered && ensureVoiceEffortXhigh(uia, vid, pm, 9000L);
            }
            log("XHIGH_READY=" + xhighOk);

            // 等待 VoiceModeForegroundService 确认激活
            long waitStart = System.currentTimeMillis();
            boolean active = false;
            while (!sStopRequested && !stopMarker.exists() && System.currentTimeMillis() - waitStart < 5000L) {
                if (isVoiceServiceActive()) { active = true; break; }
                Thread.sleep(200);
            }
            log("VOICE_ACTIVE=" + active);

            // 记录实时读到的「结束」按钮精准坐标（供挂断时精准点击；回退 876‰, 869‰ = 1086,2408）
            int endX = Math.round(w * 0.876f);
            int endY = Math.round(h * 0.869f);
            UiSnapshot endSnap = uia.snapshot(vid);
            if (endSnap.endBtn != null && endSnap.endBtn.valid()) {
                endX = endSnap.endBtn.cx();
                endY = endSnap.endBtn.cy();
                log("RECORDED_END_BTN pt=(" + endX + "," + endY + ")");
            }

            if (testOnly) {
                // 自测模式：立刻优雅点「结束」挂断并退出
                safeTap(vid, pm, endX, endY);
                Thread.sleep(350);
                if (isVoiceServiceActive()) {
                    execOut("am", "stopservice", CHATGPT_PKG + "/com.openai.voice.webrtc.VoiceModeForegroundService");
                }
                return (xhighOk && active) ? 0 : 1;
            }

            if (!active) {
                log("VOICE_NOT_STARTED_EXIT");
                return 1;
            }

            // 语音通话建立后，释放 UiAutomation 连接减少常驻开销；挂断或用户回主屏接管时自动销毁虚拟屏
            uia.close();
            uia = null;
            cleanupRef[3] = null;

            int inactiveStreak = 0;
            while (!sStopRequested) {
                if (stopMarker.exists()) {
                    log("STOP_SIGNAL_RECEIVED");
                    wakeVirtualDisplay(pm, vid);
                    injectTap(vid, (float) endX, (float) endY);
                    Thread.sleep(400);
                    if (isVoiceServiceActive()) {
                        execOut("am", "stopservice", CHATGPT_PKG + "/com.openai.voice.webrtc.VoiceModeForegroundService");
                    }
                    stopMarker.delete();
                    break;
                }
                // 若用户已解锁并在主屏打开了 ChatGPT 接管对话，自动静默退让并释放空虚拟屏（不打断主屏通话！）
                if (isMainScreenUnlocked() && isChatGptFocused(0)) {
                    log("HANDOFF_TO_MAIN_DISPLAY");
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
            return 0;
        } catch (Throwable t) {
            t.printStackTrace();
            return 1;
        } finally {
            if (uia != null) uia.close();
            releaseVirtualDisplay(idm, cb);
            closeImageReader(ir);
            new File(idFile).delete();
            log("RELEASED");
        }
    }
}
