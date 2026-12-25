import java.io.File;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Talks to the video service of a Hisense projector or TV (IHisVideoApi, HIDL). This is the service
 * the app uses to enlarge only the film. Other devices do not have it: the probe then prints ERR.
 *
 * Build and run: tools/dev/probes/build.sh VideoApi    (prints the commands)
 *
 * usage: VideoApi COMMAND [numbers] [-- COMMAND [numbers]] ...
 *
 *   get                        the part of the film shown now (call 330)
 *   set X Y W H                show this part of the film on the whole screen (call 329)
 *   format                     width, height, frames per second, a number of unknown meaning (call 259)
 *   playing                    whether something plays (call 291)
 *   apl                        average brightness of the film (call 318)
 *   glide FROM TO MS EVERY     move the zoom in small steps: FROM and TO are the edge cut off on each
 *                              side, MS the length, EVERY the time between two steps. Tells how long
 *                              the calls took. An example that zooms in and back:
 *                              glide 0 1280 900 16 -- sleep 3000 -- glide 1280 0 900 16
 *   hold MS                    keep a 2.39:1 film enlarged this long, print every change, then undo it
 *   toggle N ON_MS OFF_MS      zoom on and off N times, and end with the whole film
 *   watch MS EVERY             one line per look: time, average brightness, height of the part shown
 *   sleep MS                   wait
 *   range X Y W H, hist        a histogram of a part of the picture (calls 470, 471). A dead end: on
 *                              the one projector tried it was always empty.
 *
 * X Y W H are ten-thousandths of the film: "set 0 0 10000 10000" is the whole film, and
 * "set 1280 1280 7440 7440" enlarges it 1.344 times, which fills the screen with a 2.39:1 film.
 *
 * A zoom made with "set" or "glide" stays until something sets the whole film again. "hold" and
 * "toggle" put it back themselves, but not when adb is cut off meanwhile: start them with
 * "trap '' HUP;" in front. To end one of them early: touch /data/local/tmp/videoapi.stop
 * (and remove that file afterwards, or the next one ends at once).
 */
public class VideoApi {
    static final String INTERFACE = "vendor.vt.hs_av_service@1.0::IHisVideoApi";
    static final File STOP = new File("/data/local/tmp/videoapi.stop");

    static final int VIDEO_FORMAT = 259, IS_PLAYING = 291, BRIGHTNESS = 318, SHOW_REGION = 329,
            READ_REGION = 330, SET_RANGE = 470, READ_HISTOGRAM = 471;

    /** The edge cut off on each side, and what is left, to fill a 16:9 screen with a 2.39:1 film. */
    static final int EDGE = 1280, INNER = 7440, FULL = 10000;

    // Android's classes for HIDL calls are not in the public SDK, so they are used by name.
    static Class<?> parcel;
    static Object service;

    static Object call(int code, int... in) throws Exception {
        Object request = parcel.getConstructor().newInstance();
        Object reply = parcel.getConstructor().newInstance();
        parcel.getMethod("writeInterfaceToken", String.class).invoke(request, INTERFACE);
        for (int v : in) parcel.getMethod("writeInt32", int.class).invoke(request, v);
        Class.forName("android.os.IHwBinder").getMethod("transact", int.class, parcel, parcel, int.class)
                .invoke(service, code, request, reply, 0);
        parcel.getMethod("verifySuccess").invoke(reply);
        parcel.getMethod("releaseTemporaryStorage").invoke(request);
        return reply;
    }

    static int read(Object reply) throws Exception {
        return (Integer) parcel.getMethod("readInt32").invoke(reply);
    }

    static String clock() {
        return new SimpleDateFormat("HH:mm:ss").format(new Date());
    }

    static void print(Object line) {
        System.out.println(line);
        System.out.flush();
    }

    static Throwable root(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t;
    }

    static void nap(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && !STOP.exists()) Thread.sleep(200);
    }

    /**
     * Shows this part of the film and says whether the chip then really shows it. A film that is
     * stopped or paused must not end the loop, so nothing is thrown.
     */
    static boolean put(int x, int y, int w, int h) {
        try {
            call(SHOW_REGION, x, y, w, h);
            Object r = call(READ_REGION);
            int ret = read(r);
            read(r);
            read(r);
            read(r);
            int shown = read(r);
            boolean ok = Math.abs(shown - h) < 100;
            print(clock() + " asked " + h + " got " + shown + " ret=" + ret + (ok ? "" : "  NOT SHOWN"));
            return ok;
        } catch (Throwable t) {
            print("ERR " + root(t));
            return false;
        }
    }

    static void putBack() throws Exception {
        for (int k = 0; k < 20 && !put(0, 0, FULL, FULL); k++) Thread.sleep(1000);
    }

    static void hold(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        String last = "";
        try {
            put(EDGE, EDGE, INNER, INNER);
            while (System.currentTimeMillis() < end && !STOP.exists()) {
                String now;
                try {
                    Object r = call(READ_REGION);
                    now = "ret=" + read(r) + " " + read(r) + " " + read(r) + " " + read(r) + " " + read(r);
                    Object p = call(IS_PLAYING);
                    read(p);
                    now += " playing=" + read(p);
                } catch (Throwable t) {
                    now = "ERR " + root(t);
                }
                if (!now.equals(last)) print(clock() + " " + now);
                last = now;
                Thread.sleep(1000);
            }
        } finally {
            putBack();
        }
    }

    static void toggle(int times, long on, long off) throws Exception {
        try {
            for (int i = 0; i < times && !STOP.exists(); i++) {
                put(EDGE, EDGE, INNER, INNER);
                nap(on);
                put(0, 0, FULL, FULL);
                nap(off);
            }
        } finally {
            putBack();
        }
    }

    static void watch(long ms, long every) throws Exception {
        long end = System.currentTimeMillis() + ms;
        StringBuilder lines = new StringBuilder();
        int n = 0;
        while (System.currentTimeMillis() < end) {
            Object p = call(BRIGHTNESS);
            read(p);
            int brightness = read(p);
            Object r = call(READ_REGION);
            for (int i = 0; i < 4; i++) read(r);
            int height = read(r);
            lines.append(System.currentTimeMillis() % 1000000).append(' ').append(brightness).append(' ').append(height).append('\n');
            if (++n % 20 == 0) {
                System.out.print(lines);
                System.out.flush();
                lines.setLength(0);
            }
            Thread.sleep(every);
        }
        System.out.print(lines);
    }

    /** Fast first, slow at the end. Not the app's own curve (helper/SoftLanding.kt), but close: this measures the calls. */
    static void glide(int from, int to, int ms, int every) throws Exception {
        long start = System.nanoTime(), worst = 0, total = 0;
        int steps = 0;
        double part = 0;
        while (part < 1) {
            long begun = System.nanoTime();
            part = Math.min(1.0, (begun - start) / 1e6 / ms);
            int edge = (int) Math.round(from + (to - from) * (1 - Math.pow(1 - part, 3)));
            call(SHOW_REGION, edge, edge, FULL - 2 * edge, FULL - 2 * edge);
            long took = System.nanoTime() - begun;
            worst = Math.max(worst, took);
            total += took;
            steps++;
            long left = every * 1000000L - (System.nanoTime() - begun);
            if (left > 0) Thread.sleep(left / 1000000L, (int) (left % 1000000L));
        }
        print("glide " + from + "->" + to + " steps " + steps + " in " + (System.nanoTime() - start) / 1000000
                + " ms, call average " + total / steps / 1000 + " us, worst " + worst / 1000 + " us");
    }

    static int number(String[] a, int i) {
        return Integer.parseInt(a[i]);
    }

    static void one(String[] a) throws Exception {
        Object r;
        switch (a.length == 0 ? "" : a[0]) {
            case "get":
                r = call(READ_REGION);
                print("source region: ret=" + read(r) + " x=" + read(r) + " y=" + read(r) + " w=" + read(r) + " h=" + read(r));
                break;
            case "set":
                call(SHOW_REGION, number(a, 1), number(a, 2), number(a, 3), number(a, 4));
                print("set " + a[1] + " " + a[2] + " " + a[3] + " " + a[4] + ": accepted");
                break;
            case "apl":
                r = call(BRIGHTNESS);
                print("average brightness: ret=" + read(r) + " value=" + read(r));
                break;
            case "playing":
                r = call(IS_PLAYING);
                print("signal playing: ret=" + read(r) + " value=" + read(r));
                break;
            case "format":
                r = call(VIDEO_FORMAT);
                print("video format: ret=" + read(r) + " " + read(r) + " " + read(r) + " " + read(r) + " " + read(r));
                break;
            case "range":
                call(SET_RANGE, number(a, 1), number(a, 2), number(a, 3), number(a, 4));
                print("measuring window " + a[1] + " " + a[2] + " " + a[3] + " " + a[4] + ": accepted");
                break;
            case "hist":
                r = call(READ_HISTOGRAM);
                int ret = read(r);
                Method list = parcel.getMethod("readInt32Vector");
                Object hue = list.invoke(r), saturation = list.invoke(r), light = list.invoke(r);
                print("histogram: ret=" + ret + "\n   hue   " + hue + "\n   sat   " + saturation + "\n   light " + light);
                break;
            case "hold":
                hold(Long.parseLong(a[1]));
                break;
            case "toggle":
                toggle(number(a, 1), Long.parseLong(a[2]), Long.parseLong(a[3]));
                break;
            case "watch":
                watch(Long.parseLong(a[1]), Long.parseLong(a[2]));
                break;
            case "glide":
                glide(number(a, 1), number(a, 2), number(a, 3), number(a, 4));
                break;
            case "sleep":
                Thread.sleep(Long.parseLong(a[1]));
                break;
            default:
                print("Say what to do: get, set, format, playing, apl, glide, hold, toggle, watch, sleep, range or hist");
        }
    }

    public static void main(String[] args) {
        try {
            parcel = Class.forName("android.os.HwParcel");
            try {
                service = Class.forName("android.os.HwBinder").getMethod("getService", String.class, String.class)
                        .invoke(null, INTERFACE, "default");
            } catch (Throwable t) {
                print("ERR " + root(t) + ": this device does not have " + INTERFACE);
                System.exit(1);
            }
            print("uid " + android.os.Process.myUid() + ", interface found: " + (service != null));
            List<String> command = new ArrayList<>();
            for (String s : args) {
                if (s.equals("--")) {
                    one(command.toArray(new String[0]));
                    command.clear();
                } else {
                    command.add(s);
                }
            }
            one(command.toArray(new String[0]));
        } catch (Throwable t) {
            print("ERR " + root(t));
        }
        System.exit(0);
    }
}
