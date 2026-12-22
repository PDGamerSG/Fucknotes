import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Real input for the bench app: what `adb shell input` cannot do (a pinch, a pen with pressure at
 * its own sample rate, times on record). Run by the shell through app_process, nothing is installed.
 *
 * Every event names the bench app's uid as its target, so Android refuses to deliver it to any
 * other app: a run that is interrupted by the owner cannot touch their notes.
 *
 * Prints "I name startNanos endNanos" for each gesture, on the clock the app's recorder uses.
 */
public final class Driver {
    private static int uid;
    private static Method inject;
    private static Object manager;

    public static void main(String[] args) throws Exception {
        uid = Integer.parseInt(args[0]);
        Class<?> global = Class.forName("android.hardware.input.InputManagerGlobal");
        manager = global.getMethod("getInstance").invoke(null);
        inject = global.getMethod("injectInputEvent", InputEvent.class, int.class, int.class);
        for (int i = 1; i < args.length; i++) {
            String[] part = args[i].split(":");
            float[] n = new float[part.length];
            for (int k = 1; k < part.length; k++) {
                try { n[k] = Float.parseFloat(part[k]); } catch (NumberFormatException e) { n[k] = 0; }
            }
            long start = System.nanoTime();
            switch (part[0]) {
                case "wait": SystemClock.sleep((long) n[1]); continue;
                case "tap": swipe(n[1], n[2], n[1], n[2], 40, MotionEvent.TOOL_TYPE_FINGER); break;
                // x1:y1:x2:y2:ms, let go while still moving.
                case "fling": swipe(n[1], n[2], n[3], n[4], n[5], MotionEvent.TOOL_TYPE_FINGER); break;
                // x:y:dy:ms:times, down and back up without lifting.
                case "drag": drag(n[1], n[2], n[3], n[4], (int) n[5]); break;
                // x:y:dy:ms, two fingers side by side, let go while moving: a finger alone may draw.
                case "pan": pan(n[1], n[2], n[3], n[4]); break;
                // x:y:from:to:ms:times, distance between the fingers.
                case "pinch": pinch(n[1], n[2], n[3], n[4], n[5], (int) n[6]); break;
                // x:y:width:strokes, handwriting along a line.
                case "write": write(n[1], n[2], n[3], (int) n[4]); break;
                // x1:y1:x2:y2:ms, a pen held down (for the eraser).
                case "pen": swipe(n[1], n[2], n[3], n[4], n[5], MotionEvent.TOOL_TYPE_STYLUS); break;
                // text:gapMs
                case "type": type(part[1], (long) n[2]); break;
                case "key": key((int) n[1]); break;
                // task id: puts back the task that was in front before the run, sending it nothing.
                case "front": front((int) n[1]); break;
                default: throw new IllegalArgumentException(part[0]);
            }
            System.out.println("I " + part[0] + " " + start + " " + System.nanoTime());
        }
    }

    private static void front(int task) throws Exception {
        Object tasks = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        for (Method method : tasks.getClass().getMethods()) {
            if (method.getName().equals("moveTaskToFront")) method.invoke(tasks, null, "com.android.shell", task, 0, null);
        }
    }

    private static void send(InputEvent event) throws Exception {
        if (!(Boolean) inject.invoke(manager, event, 0, uid)) throw new IllegalStateException("The bench app is not under the pointer");
    }

    private static void motion(long down, long at, int action, int tool, float pressure, float... xy) throws Exception {
        int count = xy.length / 2;
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] where = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = tool;
            where[i] = new MotionEvent.PointerCoords();
            where[i].x = xy[i * 2];
            where[i].y = xy[i * 2 + 1];
            where[i].pressure = pressure;
            where[i].size = 0.02f;
        }
        int source = tool == MotionEvent.TOOL_TYPE_STYLUS ? InputDevice.SOURCE_STYLUS : InputDevice.SOURCE_TOUCHSCREEN;
        send(MotionEvent.obtain(down, at, action, count, ids, where, 0, 0, 1f, 1f, 0, 0, source, 0));
    }

    private static void until(long time) {
        long left = time - SystemClock.uptimeMillis();
        if (left > 0) SystemClock.sleep(left);
    }

    private static void swipe(float x1, float y1, float x2, float y2, float ms, int tool) throws Exception {
        // The panel reports a finger at about 120 Hz and the pen at 240 Hz.
        int step = tool == MotionEvent.TOOL_TYPE_STYLUS ? 4 : 8;
        long down = SystemClock.uptimeMillis();
        motion(down, down, MotionEvent.ACTION_DOWN, tool, 0.5f, x1, y1);
        for (long t = step; t < ms; t += step) {
            until(down + t);
            float f = t / ms;
            if (x1 != x2 || y1 != y2) motion(down, down + t, MotionEvent.ACTION_MOVE, tool, 0.5f, x1 + (x2 - x1) * f, y1 + (y2 - y1) * f);
        }
        until(down + (long) ms);
        motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, tool, 0f, x2, y2);
    }

    private static void drag(float x, float y, float dy, float ms, int times) throws Exception {
        long down = SystemClock.uptimeMillis();
        motion(down, down, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, 0.5f, x, y);
        for (long t = 8; t < ms * times; t += 8) {
            until(down + t);
            float f = (t % (long) ms) / ms;
            float place = f < 0.5f ? f * 2 : 2 - f * 2;
            motion(down, down + t, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, 0.5f, x, y + dy * place);
        }
        SystemClock.sleep(80);
        motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_FINGER, 0f, x, y);
    }

    private static void pinch(float x, float y, float from, float to, float ms, int times) throws Exception {
        int finger = MotionEvent.TOOL_TYPE_FINGER;
        long down = SystemClock.uptimeMillis();
        motion(down, down, MotionEvent.ACTION_DOWN, finger, 0.5f, x - from / 2, y);
        int second = MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        motion(down, down, second, finger, 0.5f, x - from / 2, y, x + from / 2, y);
        for (long t = 8; t < ms * times; t += 8) {
            until(down + t);
            float f = (t % (long) ms) / ms;
            float gap = from + (to - from) * (f < 0.5f ? f * 2 : 2 - f * 2);
            motion(down, down + t, MotionEvent.ACTION_MOVE, finger, 0.5f, x - gap / 2, y, x + gap / 2, y);
        }
        long up = SystemClock.uptimeMillis();
        int lift = MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        motion(down, up, lift, finger, 0.5f, x - from / 2, y, x + from / 2, y);
        motion(down, up, MotionEvent.ACTION_UP, finger, 0f, x - from / 2, y);
    }

    private static void pan(float x, float y, float dy, float ms) throws Exception {
        int finger = MotionEvent.TOOL_TYPE_FINGER;
        float gap = 120;
        long down = SystemClock.uptimeMillis();
        int second = 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        motion(down, down, MotionEvent.ACTION_DOWN, finger, 0.5f, x - gap, y);
        motion(down, down, MotionEvent.ACTION_POINTER_DOWN | second, finger, 0.5f, x - gap, y, x + gap, y);
        for (long t = 8; t < ms; t += 8) {
            until(down + t);
            float at = y + dy * t / ms;
            motion(down, down + t, MotionEvent.ACTION_MOVE, finger, 0.5f, x - gap, at, x + gap, at);
        }
        until(down + (long) ms);
        long up = SystemClock.uptimeMillis();
        motion(down, up, MotionEvent.ACTION_POINTER_UP | second, finger, 0.5f, x - gap, y + dy, x + gap, y + dy);
        motion(down, up, MotionEvent.ACTION_UP, finger, 0f, x - gap, y + dy);
    }

    /** Loops about as big, as fast and as far apart as someone taking notes. */
    private static void write(float x, float y, float width, int strokes) throws Exception {
        Random random = new Random(7);
        List<Long> lifts = new ArrayList<>();
        for (int s = 0; s < strokes; s++) {
            float left = x + (s * 70f) % width;
            float top = y + (float) Math.floor(s * 70f / width) * 90f;
            int points = 45 + random.nextInt(40);
            long down = SystemClock.uptimeMillis();
            for (int p = 0; p < points; p++) {
                float along = p / (points - 1f);
                double angle = along * 3 * 2 * Math.PI;
                until(down + p * 4L);
                motion(down, down + p * 4L, p == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE,
                    MotionEvent.TOOL_TYPE_STYLUS, 0.25f + 0.5f * (float) Math.sin(along * Math.PI),
                    left + along * 55 + 8 * (float) Math.sin(angle), top + 24 * (1 - (float) Math.cos(angle)));
            }
            motion(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, MotionEvent.TOOL_TYPE_STYLUS, 0f, left + 55, top);
            lifts.add(System.nanoTime());
            SystemClock.sleep(90);
        }
        for (long at : lifts) System.out.println("I lift " + at + " " + at);
    }

    private static void type(String text, long gap) throws Exception {
        KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
        for (char c : text.toCharArray()) {
            long at = System.nanoTime();
            for (KeyEvent event : map.getEvents(new char[] {c == '_' ? ' ' : c})) {
                long now = SystemClock.uptimeMillis();
                send(KeyEvent.changeTimeRepeat(event, now, 0));
            }
            System.out.println("I char " + at + " " + System.nanoTime());
            SystemClock.sleep(gap);
        }
    }

    private static void key(int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        send(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        send(new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0));
    }
}
