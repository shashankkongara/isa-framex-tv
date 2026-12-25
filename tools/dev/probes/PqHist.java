import java.lang.reflect.Method;
import java.util.List;

/**
 * Reads the brightness histogram (how many pixels have which brightness) of the film from the
 * picture service of a MediaTek chip (IPq, HIDL, call 73 getHistogram). Statistics only, no picture.
 *
 * A DEAD END for finding black bars: on the one projector tried it works, but it covers only the
 * middle three quarters of the height, so it just misses the bars. Kept so that nobody has to find
 * that out again, and because another chip may count the whole picture.
 *
 * Build and run: tools/dev/probes/build.sh PqHist    (prints the commands)
 *
 * usage: PqHist once
 *        PqHist watch SECONDS EVERY_MS [PQ_ID]
 *
 *   once    the three kinds of answer that were tried (types 0, 4 and 3), each once
 *   watch   one line per look: S, time in ms, average brightness (call 318 of the maker's video
 *           service, -1 when there is none), result code, microseconds the call took, sum of the bins,
 *           and then the 128 bins, dark to bright
 *   PQ_ID   which picture path to ask (0)
 *
 * What the numbers in the header mean is not known.
 */
public class PqHist {
    static final String PICTURE = "vendor.mediatek.hardware.pq@1.0::IPq";
    static final String VIDEO = "vendor.vt.hs_av_service@1.0::IHisVideoApi";
    static final int GET_HISTOGRAM = 73, BRIGHTNESS = 318;

    // Android's classes for HIDL calls are not in the public SDK, so they are used by name.
    static Class<?> parcel;
    static Method transact;
    static Object picture, video;

    static Object call(Object service, String token, int code, int... in) throws Exception {
        Object request = parcel.getConstructor().newInstance(), reply = parcel.getConstructor().newInstance();
        try {
            parcel.getMethod("writeInterfaceToken", String.class).invoke(request, token);
            for (int v : in) parcel.getMethod("writeInt32", int.class).invoke(request, v);
            transact.invoke(service, code, request, reply, 0);
            parcel.getMethod("verifySuccess").invoke(reply);
            return reply;
        } finally {
            parcel.getMethod("releaseTemporaryStorage").invoke(request);
            parcel.getMethod("release").invoke(request);
        }
    }

    static int read(Object reply) throws Exception {
        return (Integer) parcel.getMethod("readInt32").invoke(reply);
    }

    /** The answer as bytes; the result code goes to ret[0]. */
    @SuppressWarnings("unchecked")
    static byte[] histogram(int id, int type, int bins, int[] ret) throws Exception {
        Object reply = call(picture, PICTURE, GET_HISTOGRAM, id, type, bins);
        ret[0] = read(reply);
        List<Byte> list = (List<Byte>) parcel.getMethod("readInt8Vector").invoke(reply);
        byte[] bytes = new byte[list.size()];
        for (int i = 0; i < bytes.length; i++) bytes[i] = list.get(i);
        parcel.getMethod("release").invoke(reply);
        return bytes;
    }

    /** The bytes from one place to another as whole numbers of four bytes, each with a space in front. */
    static String numbers(byte[] b, int from, int to) {
        StringBuilder s = new StringBuilder();
        for (int i = from; i < to && i + 4 <= b.length; i += 4) s.append(' ').append(number(b, i));
        return s.toString();
    }

    static long number(byte[] b, int at) {
        return (b[at] & 255L) | (b[at + 1] & 255L) << 8 | (b[at + 2] & 255L) << 16 | (b[at + 3] & 255L) << 24;
    }

    static void show(int id, int type, int bins, int header) throws Exception {
        int[] ret = new int[1];
        byte[] b = histogram(id, type, bins, ret);
        System.out.println("type " + type + "/" + bins + ": ret=" + ret[0] + " bytes=" + b.length
                + "\n header:" + numbers(b, 0, header) + "\n bins:" + numbers(b, header, b.length));
    }

    static int brightness() {
        try {
            Object reply = call(video, VIDEO, BRIGHTNESS);
            read(reply);
            int value = read(reply);
            parcel.getMethod("release").invoke(reply);
            return value;
        } catch (Throwable t) {
            return -1;
        }
    }

    static void watch(int seconds, int every, int id) throws Exception {
        long end = System.currentTimeMillis() + 1000L * seconds;
        int[] ret = new int[1];
        while (System.currentTimeMillis() < end) {
            long time = System.currentTimeMillis();
            int brightness = brightness();
            long begun = System.nanoTime();
            byte[] b = histogram(id, 4, 128, ret);
            long us = (System.nanoTime() - begun) / 1000;
            long sum = 0;
            for (int i = 32; i + 4 <= b.length; i += 4) sum += number(b, i);
            System.out.println("S " + time + " " + brightness + " " + ret[0] + " " + us + " " + sum + numbers(b, 32, b.length));
            System.out.flush();
            Thread.sleep(every);
        }
    }

    public static void main(String[] a) {
        try {
            parcel = Class.forName("android.os.HwParcel");
            transact = Class.forName("android.os.IHwBinder").getMethod("transact", int.class, parcel, parcel, int.class);
            Method find = Class.forName("android.os.HwBinder").getMethod("getService", String.class, String.class);
            try {
                picture = find.invoke(null, PICTURE, "default");
            } catch (Throwable t) {
                while (t.getCause() != null) t = t.getCause();
                System.out.println("ERR " + t + ": this device does not have " + PICTURE);
                System.exit(1);
            }
            try {
                video = find.invoke(null, VIDEO, "default");
            } catch (Throwable t) {
                video = null; // Another maker's device: only the average brightness is missing then.
            }
            System.out.println("uid " + android.os.Process.myUid() + ", picture service found: " + (picture != null));
            if (a.length > 0 && a[0].equals("once")) {
                show(0, 0, 0, 0);
                show(0, 4, 128, 32);
                show(0, 3, 32, 12);
            } else if (a.length > 2 && a[0].equals("watch")) {
                watch(Integer.parseInt(a[1]), Integer.parseInt(a[2]), a.length > 3 ? Integer.parseInt(a[3]) : 0);
            } else {
                System.out.println("Say what to do: once, or watch SECONDS EVERY_MS [PQ_ID]");
            }
        } catch (Throwable t) {
            while (t.getCause() != null) t = t.getCause();
            System.out.println("ERR " + t);
        }
        System.exit(0);
    }
}
