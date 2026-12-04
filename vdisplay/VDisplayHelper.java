import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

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

    private static final String VOICE_SERVICE = "com.openai.voice.webrtc.VoiceModeForegroundService";
    private static final BooleanSupplier NEVER_STOP = () -> false;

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
        boolean inExistingChat;

        boolean inVoice() { return hasEffortControls() || endBtn != null; }
        boolean hasEffortControls() { return effortBtn != null || sliderBar != null; }

        void resolveSliderLabel(List<Box> boxes, List<String> levels) {
            if (sliderBar == null) return;
            String found = "";
            int maxGap = Math.max(sliderBar.height() * 4, 420);
            for (int i = 0; i < boxes.size(); i++) {
                Box label = boxes.get(i);
                int gap = sliderBar.top - label.bottom;
                if (gap < -30 || gap > maxGap || label.right < sliderBar.left || label.left > sliderBar.right) continue;
                String level = levels.get(i);
                if (!found.isEmpty() && !found.equals(level)) {
                    sliderLabelLevel = "ambiguous";
                    return;
                }
                found = level;
            }
            sliderLabelLevel = parseLevel(found);
        }
    }

    static final class UiaSession {
        Object handlerThread;
        Object uia;
        Method mGetWindowsOnAllDisplays;
        Method mGetRootInActiveWindow;
        Method mWinGetRoot, mWinIsActive, mWinIsFocused;
        Method mGetPkg;
        Method mGetDesc;
        Method mGetText;
        Method mIsEnabled;
        Method mGetChildCount;
        Method mGetChild;
        Method mGetBounds;
        Constructor<?> rectCtor;
        Field fLeft, fTop, fRight, fBottom;

        static UiaSession connect(BooleanSupplier stopped) throws Exception {
            for (int attempt = 0; ; attempt++) {
                if (stopped.getAsBoolean()) throw new InterruptedException("UiAutomation cancelled");
                UiaSession session = new UiaSession();
                try {
                    session.open();
                    return session;
                } catch (Exception e) {
                    session.close();
                    if (attempt >= 3) throw e;
                    Thread.sleep(150);
                }
            }
        }

        private void open() throws Exception {
            try {
                Class.forName("android.os.Looper").getMethod("prepareMainLooper").invoke(null);
            } catch (Throwable ignored) {}

            Class<?> htCls = Class.forName("android.os.HandlerThread");
            handlerThread = htCls.getConstructor(String.class).newInstance("b2c-uia");
            htCls.getMethod("start").invoke(handlerThread);
            Object looper = htCls.getMethod("getLooper").invoke(handlerThread);

            Object conn = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
            Class<?> uiaCls = Class.forName("android.app.UiAutomation");
            for (Constructor<?> c : uiaCls.getDeclaredConstructors()) {
                c.setAccessible(true);
                Class<?>[] pt = c.getParameterTypes();
                if (pt.length == 2 && "android.os.Looper".equals(pt[0].getName())) {
                    uia = c.newInstance(looper, conn);
                    break;
                }
            }
            if (uia == null) throw new IllegalStateException("UiAutomation constructor not found");

            // FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES = 1，不干扰已有无障碍服务
            try {
                uiaCls.getMethod("connect", int.class).invoke(uia, 1);
            } catch (NoSuchMethodException e) {
                uiaCls.getMethod("connect").invoke(uia);
            }
            Object info = uiaCls.getMethod("getServiceInfo").invoke(uia);
            if (info != null) {
                Field fl = info.getClass().getField("flags");
                // FLAG_RETRIEVE_INTERACTIVE_WINDOWS(64) | FLAG_INCLUDE_NOT_IMPORTANT_VIEWS(2)
                fl.setInt(info, fl.getInt(info) | 64 | 2);
                uiaCls.getMethod("setServiceInfo", info.getClass()).invoke(uia, info);
            }

            mGetWindowsOnAllDisplays = uiaCls.getMethod("getWindowsOnAllDisplays");
            mGetRootInActiveWindow = uiaCls.getMethod("getRootInActiveWindow");
            Class<?> winCls = Class.forName("android.view.accessibility.AccessibilityWindowInfo");
            mWinGetRoot = winCls.getMethod("getRoot");
            mWinIsActive = winCls.getMethod("isActive");
            mWinIsFocused = winCls.getMethod("isFocused");
            Class<?> nodeCls = Class.forName("android.view.accessibility.AccessibilityNodeInfo");
            mGetPkg = nodeCls.getMethod("getPackageName");
            mGetDesc = nodeCls.getMethod("getContentDescription");
            mGetText = nodeCls.getMethod("getText");
            mIsEnabled = nodeCls.getMethod("isEnabled");
            mGetChildCount = nodeCls.getMethod("getChildCount");
            mGetChild = nodeCls.getMethod("getChild", int.class);
            Class<?> rectCls = Class.forName("android.graphics.Rect");
            mGetBounds = nodeCls.getMethod("getBoundsInScreen", rectCls);
            rectCtor = rectCls.getConstructor();
            fLeft = rectCls.getField("left");
            fTop = rectCls.getField("top");
            fRight = rectCls.getField("right");
            fBottom = rectCls.getField("bottom");
        }

        synchronized void close() {
            if (uia != null) {
                try { uia.getClass().getMethod("disconnect").invoke(uia); } catch (Throwable ignored) {}
                uia = null;
            }
            if (handlerThread != null) {
                try { handlerThread.getClass().getMethod("quitSafely").invoke(handlerThread); } catch (Throwable ignored) {}
                handlerThread = null;
            }
        }

        private List<?> windows(int displayId) throws Exception {
            Object all = mGetWindowsOnAllDisplays.invoke(uia);
            Object list = all.getClass().getMethod("get", int.class).invoke(all, displayId);
            return list instanceof List ? (List<?>) list : java.util.Collections.emptyList();
        }

        private boolean chatGptRoot(Object root) throws Exception {
            return root != null && CHATGPT_PKG.contentEquals(String.valueOf(mGetPkg.invoke(root)));
        }

        synchronized boolean chatGptFocusedOnMain() {
            try {
                for (Object window : windows(0)) {
                    try {
                        if (Boolean.TRUE.equals(mWinIsActive.invoke(window))
                                && Boolean.TRUE.equals(mWinIsFocused.invoke(window))) {
                            return chatGptRoot(mWinGetRoot.invoke(window));
                        }
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
            return false;
        }

        synchronized UiSnapshot snapshot(int displayId) {
            UiSnapshot snap = new UiSnapshot();
            List<Box> labelBoxes = new ArrayList<>();
            List<String> labelLevels = new ArrayList<>();
            try {
                List<?> wins = windows(displayId);
                for (Object window : wins) {
                    try {
                        Object root = mWinGetRoot.invoke(window);
                        if (chatGptRoot(root)) walkNode(root, snap, labelBoxes, labelLevels, 0);
                    } catch (Exception ignored) {}
                }
                if (wins.isEmpty() && displayId == 0) {
                    Object root = mGetRootInActiveWindow.invoke(uia);
                    if (chatGptRoot(root)) walkNode(root, snap, labelBoxes, labelLevels, 0);
                }
            } catch (Exception ignored) {}
            snap.resolveSliderLabel(labelBoxes, labelLevels);
            return snap;
        }

        private void walkNode(Object node, UiSnapshot snap, List<Box> labelBoxes, List<String> labelLevels, int depth) throws Exception {
            if (node == null || depth > 128) return;
            CharSequence pkgCs = (CharSequence) mGetPkg.invoke(node);
            if (pkgCs != null && CHATGPT_PKG.equals(pkgCs.toString())) {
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
                                snap.inExistingChat = true;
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
                                labelLevels.add(tl.replace('\u00a0', ' ').replace("extra-high", "extra high"));
                            }
                        }
                    }
                }
            }
            int childCount = (Integer) mGetChildCount.invoke(node);
            for (int i = 0; i < childCount; i++) {
                Object child = mGetChild.invoke(node, i);
                if (child != null) walkNode(child, snap, labelBoxes, labelLevels, depth + 1);
            }
        }

        private Box readBox(Object node) throws Exception {
            Object r = rectCtor.newInstance();
            mGetBounds.invoke(node, r);
            return new Box(fLeft.getInt(r), fTop.getInt(r), fRight.getInt(r), fBottom.getInt(r));
        }
    }

    static String parseLevel(String s) {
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

    static boolean isSliderLabelText(String s) {
        if (s == null || s.isEmpty() || s.length() > 28) return false;
        String clean = s.replace('\u00a0', ' ').trim().toLowerCase(Locale.ROOT);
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
            String stateDir = "/data/local/tmp/breeno2chatgpt.state/";
            String stateFile = args.length > 5 ? args[5] : stateDir + "vdisplay.state";
            String stopFile = args.length > 6 ? args[6] : stateDir + "vdisplay.stop";
            int rc = runVscreenSession(subMode, w, h, dpi, stateFile, stopFile, testOnly);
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
        if (displayId <= 0) return;
        if (pm == null) {
            log("WAKE_DISPLAY_FAILED display=" + displayId + ": power service unavailable");
            return;
        }
        try {
            pm.getClass().getMethod("wakeUpWithDisplayId",
                    long.class, int.class, String.class, String.class, int.class)
                    .invoke(pm, uptimeMillis(), 2, "breeno2chatgpt:vscreen", "com.android.shell", displayId);
        } catch (Exception e) {
            log("WAKE_DISPLAY_FAILED display=" + displayId + ": " + e);
        }
    }

    private static boolean injectTap(int displayId, float x, float y, BooleanSupplier mayTap) {
        if (!mayTap.getAsBoolean()) return false;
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

            if (!mayTap.getAsBoolean()) return false;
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
            if (ok1) return ok2;
        } catch (Throwable ignored) {}
        if (!mayTap.getAsBoolean()) return false;
        return execOut("input", "-d", String.valueOf(displayId), "tap",
                String.valueOf(Math.round(x)), String.valueOf(Math.round(y))).ok();
    }

    static final class CommandResult {
        final int code;
        final String output;
        CommandResult(int code, String output) { this.code = code; this.output = output; }
        boolean ok() { return code == 0 && !output.contains("Error:") && !output.contains("Exception"); }
    }

    private static CommandResult execOut(String... cmd) {
        return execOut(NEVER_STOP, cmd);
    }

    private static CommandResult execOut(BooleanSupplier stopped, String... cmd) {
        Process process = null;
        try {
            if (stopped.getAsBoolean()) return new CommandResult(-1, "cancelled");
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            process = p;
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                try (InputStream in = p.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        if (output.size() < 262144) output.write(buffer, 0, n);
                    }
                } catch (IOException ignored) {}
            }, "b2c-command-output");
            reader.setDaemon(true);
            reader.start();
            boolean complete = false;
            if (stopped == NEVER_STOP) {
                complete = p.waitFor(5, TimeUnit.SECONDS);
            } else {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!stopped.getAsBoolean() && System.nanoTime() < deadline) {
                    if (p.waitFor(200, TimeUnit.MILLISECONDS)) {
                        complete = true;
                        break;
                    }
                }
            }
            if (complete) {
                reader.join(200);
                return new CommandResult(p.exitValue(), output.toString("UTF-8"));
            }
            p.destroyForcibly();
            return new CommandResult(-1, stopped.getAsBoolean() ? "cancelled" : "timeout after 5s");
        } catch (Exception e) {
            if (process != null) process.destroyForcibly();
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return new CommandResult(-1, e.toString());
        }
    }

    private enum VoiceService { ACTIVE, INACTIVE, UNKNOWN }

    private static VoiceService voiceService(BooleanSupplier stopped) {
        CommandResult result = execOut(stopped, "dumpsys", "-t", "1", "activity", "services", CHATGPT_PKG);
        if (!result.ok() || result.output.contains("DUMP TIMEOUT")) return VoiceService.UNKNOWN;
        return result.output.contains(VOICE_SERVICE) ? VoiceService.ACTIVE : VoiceService.INACTIVE;
    }

    private static boolean isMainScreenUnlocked(BooleanSupplier stopped) {
        try {
            Object pm = getIPowerManager();
            Object wm = getIWindowManager();
            boolean interactive = (Boolean) pm.getClass().getMethod("isInteractive").invoke(pm);
            return interactive && !(Boolean) wm.getClass().getMethod("isKeyguardLocked").invoke(wm);
        } catch (Exception ignored) {}
        CommandResult power = execOut(stopped, "dumpsys", "-t", "1", "power");
        if (!power.ok() || !power.output.contains("mWakefulness=Awake")
                || power.output.contains("Display Power: state=OFF") || power.output.contains("Display Power: state=DOZE")) {
            return false;
        }
        CommandResult trust = execOut(stopped, "dumpsys", "-t", "1", "trust");
        if (!trust.ok() || !trust.output.matches("(?s).*\\(current\\)[^\\n]*deviceLocked=(0|false)([,\\s]|$).*")) {
            return false;
        }
        CommandResult policy = execOut(stopped, "dumpsys", "-t", "1", "window", "policy");
        return policy.ok() && keyguardHidden(policy.output);
    }

    static boolean keyguardHidden(String policy) {
        boolean hidden = false;
        int delegateIndent = -1;
        for (String line : policy.split("\n")) {
            String value = line.trim();
            if (value.isEmpty()) continue;
            int indent = line.indexOf(value);
            if (value.equals("KeyguardServiceDelegate") || value.equals("KeyguardServiceDelegate:")) {
                delegateIndent = indent;
                continue;
            }
            if (indent <= delegateIndent) delegateIndent = -1;
            if (value.matches("(mKeyguardShowing|mShowingLockscreen|mKeyguardOccluded|inputRestricted|mDreamingLockscreen)=true")
                    || (delegateIndent >= 0 && (value.equals("showing=true") || value.equals("screenState=SCREEN_STATE_OFF")))) {
                return false;
            }
            if (delegateIndent >= 0 && value.equals("showing=false")) hidden = true;
        }
        return hidden;
    }

    private static boolean mainChatGptFocused(BooleanSupplier stopped) {
        CommandResult result = execOut(stopped, "dumpsys", "-t", "1", "window", "displays");
        if (!result.ok()) return false;
        boolean main = false;
        for (String line : result.output.split("\n")) {
            if (line.contains("Display: mDisplayId=")) {
                main = line.matches(".*mDisplayId=0(\\s.*)?");
            } else if (main && line.contains("mCurrentFocus=") && line.contains(CHATGPT_PKG + "/")) {
                return true;
            }
        }
        return false;
    }

    interface VoiceUi {
        UiSnapshot snapshot();
        boolean tap(int x, int y);
        boolean stopped();
        long now();
        void pause(long milliseconds) throws InterruptedException;
    }

    private static final class AndroidVoiceUi implements VoiceUi {
        final UiaSession uia;
        final int display;
        final Object power;
        final BooleanSupplier stop;

        AndroidVoiceUi(UiaSession uia, int display, Object power, BooleanSupplier stop) {
            this.uia = uia;
            this.display = display;
            this.power = power;
            this.stop = stop;
        }

        public UiSnapshot snapshot() { return uia.snapshot(display); }
        public boolean stopped() { return stop.getAsBoolean(); }
        public long now() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }
        public void pause(long ms) throws InterruptedException {
            while (ms > 0 && !stopped()) {
                long step = Math.min(200, ms);
                Thread.sleep(step);
                ms -= step;
            }
        }

        public boolean tap(int x, int y) {
            synchronized (uia) {
                if (stopped()) return false;
                if (display > 0) wakeVirtualDisplay(power, display);
                return injectTap(display, x, y, () -> !stopped()
                        && (display > 0 || (isMainScreenUnlocked(stop) && uia.chatGptFocusedOnMain())));
            }
        }
    }

    private static boolean tap(VoiceUi ui, Box box) {
        return box != null && ui.tap(box.cx(), box.cy());
    }

    private static boolean tapSlider(VoiceUi ui, Box slider, int permille) {
        return ui.tap(Math.round(slider.left + slider.width() * (permille / 1000.0f)), slider.cy());
    }

    private static boolean closeSlider(VoiceUi ui, UiSnapshot snap) {
        if (snap.closeBtn != null) return tap(ui, snap.closeBtn);
        Box bar = snap.sliderBar;
        return bar != null && ui.tap(bar.cx(), Math.max(200, bar.top - bar.height() * 2));
    }

    private static UiSnapshot awaitSlider(VoiceUi ui, long deadline) throws InterruptedException {
        UiSnapshot snap = ui.snapshot();
        while (!ui.stopped() && ui.now() < deadline && snap.sliderBar == null) {
            ui.pause(110);
            snap = ui.snapshot();
        }
        return snap;
    }

    private static final int SAFE_LOW_PERMILLE = 200;

    static int nextSliderPosition(String level, int current) {
        if ("pro".equals(level)) return current > 575 ? current - 50 : SAFE_LOW_PERMILLE;
        if ("lower".equals(level) && current < 765) return Math.min(765, current + 40);
        // Ambiguous or unavailable labels do not justify moving right toward Pro.
        return current;
    }

    enum EffortResult { XHIGH, NOT_CONFIRMED, UNSAFE }

    static EffortResult ensureVoiceEffortXhigh(VoiceUi ui, long timeoutMs) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        UiSnapshot snap = ui.snapshot();
        boolean mayBePro = false;
        int position = 725;
        for (int attempt = 0; attempt < 5 && !ui.stopped() && ui.now() < deadline; attempt++) {
            while (!ui.stopped() && ui.now() < deadline && !snap.hasEffortControls()) {
                ui.pause(110);
                snap = ui.snapshot();
            }
            if (ui.stopped() || !snap.hasEffortControls()) break;
            String selected = snap.sliderBar == null ? snap.effortLevel : snap.sliderLabelLevel;
            if ("pro".equals(selected)) {
                mayBePro = true;
                position = nextSliderPosition(selected, position);
                if (position == SAFE_LOW_PERMILLE) break;
            }
            if (snap.sliderBar == null) {
                if ("xhigh".equals(selected)) {
                    log("EFFORT_CONFIRMED_XHIGH");
                    return EffortResult.XHIGH;
                }
                if (!tap(ui, snap.effortBtn)) break;
                snap = awaitSlider(ui, Math.min(deadline, ui.now() + 1800));
                if (snap.sliderBar == null) continue;
                if ("pro".equals(snap.sliderLabelLevel) && !"pro".equals(selected)) {
                    mayBePro = true;
                    position = nextSliderPosition("pro", position);
                    if (position == SAFE_LOW_PERMILLE) break;
                }
            }

            if (!"xhigh".equals(snap.sliderLabelLevel)) {
                if (!tapSlider(ui, snap.sliderBar, position)) break;
                // Even a plausible coordinate can hit Pro if the slider layout changes.
                mayBePro = true;
                ui.pause(220);
                snap = ui.snapshot();
            }
            if (snap.sliderBar != null && "pro".equals(snap.sliderLabelLevel)) continue;
            if (snap.sliderBar != null && "lower".equals(snap.sliderLabelLevel)) {
                position = nextSliderPosition("lower", position);
                continue;
            }

            // Multiple labels can be visible on the slider. Verify the actual selection on the dashboard.
            if (snap.sliderBar != null && closeSlider(ui, snap)) {
                long verify = Math.min(deadline, ui.now() + 1000);
                while (!ui.stopped() && ui.now() < verify) {
                    ui.pause(110);
                    snap = ui.snapshot();
                    if (snap.sliderBar == null && snap.effortBtn != null) break;
                }
            }
            if (snap.sliderBar == null && "xhigh".equals(snap.effortLevel)) {
                log("EFFORT_CONFIRMED_XHIGH");
                return EffortResult.XHIGH;
            }
            if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) {
                position = nextSliderPosition("lower", position);
            }
        }
        if (!ui.stopped()) {
            // Re-read the latest controls before correcting. If the safe level cannot be
            // confirmed, end this voice UI when it is still safe to interact with it.
            snap = ui.snapshot();
            if (mayBePro || "pro".equals(snap.effortLevel) || "pro".equals(snap.sliderLabelLevel)) {
                if (!restoreSafeEffort(ui, snap)) {
                    log(tap(ui, ui.snapshot().endBtn) ? "EFFORT_PRO_HANGUP" : "EFFORT_PRO_UNCONFIRMED");
                    return EffortResult.UNSAFE;
                }
            }
        }
        log("EFFORT_XHIGH_UNCONFIRMED");
        return EffortResult.NOT_CONFIRMED;
    }

    static boolean restoreSafeEffort(VoiceUi ui, UiSnapshot snap) throws InterruptedException {
        for (int attempt = 0; attempt < 2 && !ui.stopped(); attempt++) {
            if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) return true;
            if (snap.sliderBar == null && tap(ui, snap.effortBtn)) {
                snap = awaitSlider(ui, ui.now() + 500);
            }
            if (snap.sliderBar != null && tapSlider(ui, snap.sliderBar, SAFE_LOW_PERMILLE)) {
                ui.pause(220);
                snap = ui.snapshot();
                if (snap.sliderBar != null) {
                    closeSlider(ui, snap);
                    ui.pause(220);
                    snap = ui.snapshot();
                }
                if (snap.sliderBar == null && "lower".equals(snap.effortLevel)) {
                    log("EFFORT_RESTORED_SAFE_LOWER");
                    return true;
                }
            } else {
                ui.pause(110);
                snap = ui.snapshot();
            }
        }
        return false;
    }

    private static boolean startChatGpt(int display, String url, BooleanSupplier stopped) {
        List<String> args = new ArrayList<>(java.util.Arrays.asList("am", "start"));
        if (display > 0) {
            args.add("--display");
            args.add(Integer.toString(display));
        }
        java.util.Collections.addAll(args, "-a", "android.intent.action.VIEW", "-d", url, CHATGPT_PKG);
        CommandResult result = execOut(stopped, args.toArray(new String[0]));
        if (!result.ok()) log("START_FAILED rc=" + result.code + " " + result.output.trim());
        return result.ok();
    }

    static boolean enterFreshChatVoice(VoiceUi ui, long timeoutMs, Runnable startingVoice) throws InterruptedException {
        long deadline = ui.now() + timeoutMs;
        ui.pause(250);
        boolean clickedStart = false;
        long retryAt = 0;
        while (!ui.stopped() && ui.now() < deadline) {
            UiSnapshot snap = ui.snapshot();
            if (snap.inVoice()) {
                if (clickedStart && snap.hasEffortControls() && !snap.inExistingChat) return true;
            } else if (snap.newChatBtn != null || snap.inExistingChat) {
                clickedStart = false;
                if (ui.now() >= retryAt && tap(ui, snap.newChatBtn)) {
                    retryAt = ui.now() + 700;
                    ui.pause(250);
                    continue;
                }
            } else if (ui.now() >= retryAt && snap.startBtn != null) {
                startingVoice.run();
                if (tap(ui, snap.startBtn)) {
                    clickedStart = true;
                    retryAt = ui.now() + 1500;
                    ui.pause(220);
                    continue;
                }
            }
            ui.pause(110);
        }
        if (!ui.stopped()) log("FRESH_VOICE_UNCONFIRMED: no verified new chat voice UI");
        return false;
    }

    private static int runMainDisplayFlow(boolean appMode) {
        BooleanSupplier stopped = () -> sStopRequested;
        AtomicBoolean cleaned = new AtomicBoolean();
        UiaSession[] session = new UiaSession[1];
        Runnable cleanup = () -> {
            synchronized (session) {
                if (session[0] != null && cleaned.compareAndSet(false, true)) session[0].close();
            }
        };
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            cleanup.run();
        }, "b2c-main-cleanup"));
        try {
            if (!isMainScreenUnlocked(stopped)) {
                log("MAIN_LOCKED_FALLBACK_VOICE");
                return startChatGpt(0, VOICE_URL, stopped) ? 0 : 1;
            }
            synchronized (session) {
                session[0] = UiaSession.connect(stopped);
            }
            VoiceUi ui = new AndroidVoiceUi(session[0], 0, null, stopped);
            if (!startChatGpt(0, appMode ? NEW_CHAT_URL : VOICE_URL, stopped)) return 1;
            if (appMode && !enterFreshChatVoice(ui, 8000, () -> {})) return 1;
            return ensureVoiceEffortXhigh(ui, appMode ? 8000 : 10000) == EffortResult.XHIGH ? 0 : 1;
        } catch (Exception e) {
            log("MAIN_FLOW_ERROR: " + e);
            return 1;
        } finally {
            cleanup.run();
        }
    }

    private static final class VscreenSession {
        final File stateFile, stopMarker;
        final int pid;
        final long started = System.currentTimeMillis() / 1000;
        final AtomicBoolean cleaned = new AtomicBoolean();
        Object dm, callback, power, reader, imageThread;
        UiaSession uia;
        int display = -1;
        Box recordedEnd;
        volatile boolean mayOwnVoice;
        volatile String reason = "ERROR";

        VscreenSession(String statePath, String stopPath) throws Exception {
            stateFile = new File(statePath).getAbsoluteFile();
            stopMarker = new File(stopPath);
            pid = (Integer) Class.forName("android.os.Process").getMethod("myPid").invoke(null);
        }

        boolean stopped() {
            if (sStopRequested) return true;
            try {
                return stopMarker.exists() && new String(Files.readAllBytes(stopMarker.toPath()), StandardCharsets.UTF_8)
                        .trim().equals(Integer.toString(pid));
            } catch (IOException ignored) {
                return false;
            }
        }

        void publish(String state) throws IOException {
            File temporary = new File(stateFile + ".tmp." + pid);
            String contents = "STATE=" + state + "\nPID=" + pid + "\nDISPLAY=" + Math.max(display, 0)
                    + "\nSTARTED=" + started + "\nREASON=" + reason + "\n";
            Files.write(temporary.toPath(), contents.getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), stateFile.toPath(), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        }

        synchronized void open(int w, int h, int dpi) throws Exception {
            if (stopped()) return;
            reason = "INITIALIZING";
            publish("STARTING");
            dm = getIDisplayManager();
            power = getIPowerManager();
            callback = createCallback();
            reader = createImageReader(w, h);
            Class<?> ht = Class.forName("android.os.HandlerThread");
            imageThread = ht.getConstructor(String.class).newInstance("b2c-image-drain");
            ht.getMethod("start").invoke(imageThread);
            Class<?> handler = Class.forName("android.os.Handler");
            Object drainHandler = handler.getConstructor(Class.forName("android.os.Looper"))
                    .newInstance(ht.getMethod("getLooper").invoke(imageThread));
            drainImages(reader, drainHandler);
            display = createVirtualDisplay(dm, callback, getSurface(reader), w, h, dpi);
            if (display <= 0) throw new IllegalStateException("CREATE_FAILED display=" + display);
            publish("STARTING");
            wakeVirtualDisplay(power, display);
        }

        synchronized UiaSession openUia() throws Exception {
            if (stopped()) throw new InterruptedException("virtual display cancelled");
            uia = UiaSession.connect(this::stopped);
            return uia;
        }

        synchronized boolean activate() throws IOException {
            if (stopped() || cleaned.get()) return false;
            reason = "CONNECTED";
            publish("ACTIVE");
            uia.close();
            uia = null;
            return true;
        }

        private boolean hangup() throws InterruptedException {
            wakeVirtualDisplay(power, display);
            try {
                if (uia == null) uia = UiaSession.connect(() -> false);
                Box live = uia.snapshot(display).endBtn;
                Box end = live == null ? recordedEnd : live;
                if (end != null) {
                    for (int attempt = 0; attempt < 2; attempt++) {
                        if (injectTap(display, end.cx(), end.cy(), () -> true)) {
                            for (int wait = 0; wait < 5; wait++) {
                                Thread.sleep(200);
                                if (voiceService(NEVER_STOP) == VoiceService.INACTIVE) return true;
                            }
                        }
                        wakeVirtualDisplay(power, display);
                        Box refreshed = uia.snapshot(display).endBtn;
                        if (refreshed != null) end = refreshed;
                    }
                }
            } catch (Exception e) {
                log("HANGUP_TAP_FAILED: " + e);
            }
            if (voiceService(NEVER_STOP) == VoiceService.INACTIVE) return true;
            if (isMainScreenUnlocked(NEVER_STOP) && mainChatGptFocused(NEVER_STOP)) {
                reason = "HANDOFF_TO_MAIN_DISPLAY";
                return true;
            }
            CommandResult stop = execOut("am", "stopservice", CHATGPT_PKG + "/" + VOICE_SERVICE);
            if (!stop.ok()) log("HANGUP_SERVICE_FAILED: " + stop.output.trim());
            for (int i = 0; i < 3; i++) {
                if (voiceService(NEVER_STOP) == VoiceService.INACTIVE) return true;
                Thread.sleep(200);
            }
            return false;
        }

        synchronized void cleanup(boolean shouldHangup) {
            if (!cleaned.compareAndSet(false, true)) return;
            publishCleanup("STOPPING");
            try {
                if (shouldHangup && display > 0 && mayOwnVoice && !hangup()) reason = "HANGUP_UNCONFIRMED";
            } catch (Exception e) {
                reason = "HANGUP_UNCONFIRMED";
                log("HANGUP_ERROR: " + e);
            } finally {
                if (uia != null) uia.close();
                releaseVirtualDisplay(dm, callback);
                closeImageReader(reader);
                if (imageThread != null) {
                    try { imageThread.getClass().getMethod("quitSafely").invoke(imageThread); }
                    catch (Exception e) { log("IMAGE_THREAD_CLOSE_FAILED: " + e); }
                }
                publishCleanup("ENDED");
                log("RELEASED reason=" + reason);
            }
        }

        private void publishCleanup(String state) {
            try { publish(state); } catch (IOException e) { log("STATE_WRITE_FAILED: " + e); }
        }
    }

    private static void drainImages(Object reader, Object handler) throws Exception {
        Class<?> listener = Class.forName("android.media.ImageReader$OnImageAvailableListener");
        Method acquire = reader.getClass().getMethod("acquireLatestImage");
        Method close = Class.forName("android.media.Image").getMethod("close");
        Object proxy = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (p, m, args) -> {
            if (m.getName().equals("onImageAvailable")) {
                try {
                    Object image = acquire.invoke(reader);
                    if (image != null) close.invoke(image);
                } catch (ReflectiveOperationException ignored) {
                    // ImageReader can be closed while a callback is queued.
                }
            }
            return null;
        });
        reader.getClass().getMethod("setOnImageAvailableListener", listener, Class.forName("android.os.Handler"))
                .invoke(reader, proxy, handler);
    }

    private static int runVscreenSession(String mode, int w, int h, int dpi, String state, String stop, boolean testOnly) {
        final VscreenSession session;
        try {
            session = new VscreenSession(state, stop);
        } catch (Exception e) {
            log("SESSION_INIT_ERROR: " + e);
            return 1;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            sStopRequested = true;
            if (!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason) && !session.cleaned.get()) session.reason = "SIGNAL";
            session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
        }, "b2c-vscreen-cleanup"));

        try {
            session.open(w, h, dpi);
            if (session.stopped()) return 0;
            int display = session.display;
            UiaSession automation = session.openUia();
            VoiceUi ui = new AndroidVoiceUi(automation, display, session.power, session::stopped);
            execOut(session::stopped, "cmd", "appops", "set", CHATGPT_PKG, "PLAY_AUDIO", "allow");
            boolean appMode = !"voice_xhigh".equals(mode);
            // /voice can start the service asynchronously, even during a stop request.
            session.mayOwnVoice = !appMode;
            if (!startChatGpt(display, appMode ? NEW_CHAT_URL : VOICE_URL, session::stopped)) {
                session.reason = "START_FAILED";
                return 1;
            }
            if (appMode && !enterFreshChatVoice(ui, 9000, () -> session.mayOwnVoice = true)) {
                session.reason = "FRESH_VOICE_UNCONFIRMED";
                return 1;
            }
            session.recordedEnd = ui.snapshot().endBtn;
            EffortResult effort = ensureVoiceEffortXhigh(ui, 9000);
            log("XHIGH_READY=" + (effort == EffortResult.XHIGH));
            if (effort == EffortResult.UNSAFE) {
                session.reason = "EFFORT_PRO_UNCONFIRMED";
                return 1;
            }
            if (session.stopped()) return 0;
            long connectDeadline = ui.now() + 5000;
            while (!session.stopped() && ui.now() < connectDeadline) {
                if (voiceService(session::stopped) == VoiceService.ACTIVE) {
                    Box liveEnd = ui.snapshot().endBtn;
                    if (liveEnd != null) session.recordedEnd = liveEnd;
                    if (testOnly) {
                        session.reason = "TEST_COMPLETE";
                        return effort == EffortResult.XHIGH ? 0 : 1;
                    }
                    return session.activate() ? keepVscreenAlive(session) : 0;
                }
                ui.pause(200);
            }
            session.reason = "VOICE_NOT_STARTED";
            return 1;
        } catch (Exception e) {
            if (session.stopped()) return 0;
            session.reason = "ERROR";
            log("VSCREEN_ERROR: " + e);
            return 1;
        } finally {
            if (session.stopped() && !sStopRequested) session.reason = "STOP_REQUESTED";
            session.cleanup(!"HANDOFF_TO_MAIN_DISPLAY".equals(session.reason));
        }
    }

    private static int keepVscreenAlive(VscreenSession session) throws InterruptedException {
        int inactive = 0;
        for (int ticks = 0; !session.stopped(); ticks++) {
            if (ticks == 10) {
                ticks = 0;
                if (isMainScreenUnlocked(session::stopped) && mainChatGptFocused(session::stopped)) {
                    session.reason = "HANDOFF_TO_MAIN_DISPLAY";
                    return 0;
                }
                if (voiceService(session::stopped) == VoiceService.INACTIVE) {
                    if (++inactive >= 2) {
                        session.reason = "VOICE_ENDED";
                        return 0;
                    }
                } else {
                    inactive = 0;
                }
            }
            Thread.sleep(200);
        }
        return 0;
    }
}
