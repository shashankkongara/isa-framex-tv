import android.os.IBinder;
import android.os.Parcel;
import org.json.JSONObject;

/**
 * Asks a Hisense projector or TV for the colour of single points of the projected picture, menus
 * included ("pixel_report" of IHisSystemApiAidl). This is how the app finds the black bars in films
 * that are black in every screenshot. It is a light meter for a few points, not a way to copy a
 * picture: one point takes a whole frame. Other devices do not have the service.
 *
 * Build and run: tools/dev/probes/build.sh Points    (prints the commands)
 *
 * The service answers with the colour of the point named ONE CALL BEFORE, once per frame. Commands
 * that ask only once per point (scan without REPEAT) therefore show each value one place late.
 *
 * usage: Points COMMAND ...
 *
 *   at X Y [TIMES]             the same point several times (5), 40 ms apart
 *   paced GAP_MS X,Y [X,Y ...] a list of points, three rounds: names a point, waits, reads it. This is
 *                              the right way to read points; GAP_MS 20 is enough at 60 Hz
 *   scan STEP X,X,... [REPEAT] down the picture in steps of STEP, one column per X. REPEAT asks
 *                              each point that often and shows the last answer
 *   rate N                     how long one call takes, over N calls
 *   lag BAR_X BAR_Y FILM_X FILM_Y   jumps between a point in a bar and one in the film, and shows
 *                              after how many milliseconds the answer follows
 *
 * X and Y go from 0 to 10000 (ten-thousandths of the width and height). Colours are printed R/G/B,
 * each 0 to 255. Example, a column through the middle: paced 20 5000,300 5000,1000 5000,5000
 */
public class Points {
    static final String INTERFACE = "vendor.vt.hs_av_service.IHisSystemApiAidl";

    /** getItem, the first call of the interface. It only reads. */
    static final int GET_ITEM = 1;

    static IBinder service;

    /** Names this point, and returns the colour of the one named before. */
    static int[] colour(int x, int y) throws Exception {
        Parcel request = Parcel.obtain(), reply = Parcel.obtain();
        try {
            request.writeInterfaceToken(INTERFACE);
            request.writeString("{\"get_value\":[\"pixel_report\"],\"x\":" + x + ",\"y\":" + y + "}");
            if (!service.transact(GET_ITEM, request, reply, 0)) return null;
            reply.readException();
            String answer = reply.readString();
            if (answer == null) return null;
            JSONObject o = new JSONObject(answer);
            return new int[] {o.getInt("R"), o.getInt("G"), o.getInt("B")};
        } finally {
            request.recycle();
            reply.recycle();
        }
    }

    static String text(int[] c) {
        return c == null ? "-" : c[0] + "/" + c[1] + "/" + c[2];
    }

    static double msSince(long start) {
        return (System.nanoTime() - start) / 1e6;
    }

    static int number(String s) {
        return Integer.parseInt(s);
    }

    static void at(int x, int y, int times) throws Exception {
        StringBuilder line = new StringBuilder(x + "," + y + ":");
        for (int i = 0; i < times; i++) {
            line.append(' ').append(text(colour(x, y)));
            Thread.sleep(40);
        }
        System.out.println(line);
    }

    static void paced(int gap, String[] a) throws Exception {
        for (int round = 0; round < 3; round++) {
            StringBuilder line = new StringBuilder();
            long start = System.nanoTime();
            for (int i = 2; i < a.length; i++) {
                String[] p = a[i].split(",");
                colour(number(p[0]), number(p[1]));
                Thread.sleep(gap);
                line.append("  ").append(a[i]).append('=').append(text(colour(number(p[0]), number(p[1]))));
            }
            System.out.printf("%s   %.0f ms%n", line, msSince(start));
        }
    }

    static void scan(int step, String[] columns, int repeat) throws Exception {
        long start = System.nanoTime();
        int asked = 0;
        for (int y = 0; y <= 10000; y += step) {
            StringBuilder line = new StringBuilder(String.format("%5d ", y));
            for (String x : columns) {
                int[] c = null;
                for (int i = 0; i < repeat; i++, asked++) c = colour(number(x), y);
                line.append(String.format(" %14s", text(c)));
            }
            System.out.println(line);
        }
        System.out.printf("points %d in %.0f ms%n", asked, msSince(start));
    }

    static void rate(int n) throws Exception {
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) colour(3000 + 37 * i % 4000, 5000);
        System.out.println("ms per point: " + msSince(start) / n);
    }

    static void lag(int barX, int barY, int filmX, int filmY) throws Exception {
        for (int k = 0; k < 14; k++) {
            boolean inBar = k % 2 == 0;
            StringBuilder line = new StringBuilder(inBar ? "bar  :" : "film :");
            String last = "";
            long start = System.nanoTime();
            while (msSince(start) < 90) {
                String now = text(colour(inBar ? barX : filmX, inBar ? barY : filmY));
                if (!now.equals(last)) line.append(String.format("  %.0fms %s", msSince(start), now));
                last = now;
            }
            System.out.println(line);
        }
    }

    public static void main(String[] a) {
        try {
            service = (IBinder) Class.forName("android.os.ServiceManager").getMethod("checkService", String.class)
                    .invoke(null, INTERFACE + "/default");
            System.out.println("service found: " + (service != null));
            if (service != null) {
                switch (a.length == 0 ? "" : a[0]) {
                    case "at": at(number(a[1]), number(a[2]), a.length > 3 ? number(a[3]) : 5); break;
                    case "paced": paced(number(a[1]), a); break;
                    case "scan": scan(number(a[1]), a[2].split(","), a.length > 3 ? number(a[3]) : 1); break;
                    case "rate": rate(number(a[1])); break;
                    case "lag": lag(number(a[1]), number(a[2]), number(a[3]), number(a[4])); break;
                    default: System.out.println("Say what to do: at, paced, scan, rate or lag");
                }
            }
        } catch (Throwable t) {
            while (t.getCause() != null) t = t.getCause();
            System.out.println("ERR " + t);
        }
        System.exit(0);
    }
}
