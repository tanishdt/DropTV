import java.lang.reflect.Method;
import java.util.List;

/** Runs on the TV. "watch" prints what is playing every 2 seconds; "seek <ms>" jumps. */
public class MediaHelper {
    public static void main(String[] args) throws Exception {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "media_session");
        Object manager = wrap("android.media.session.ISessionManager", binder);
        while (true) {
            Object sessions = null;
            for (Method m : manager.getClass().getMethods()) {
                if (m.getName().equals("getSessions")) sessions = m.invoke(manager, null, 0);
            }
            List<?> list = (List<?>) sessions;
            Object session = list.isEmpty() ? null
                    : wrap("android.media.session.ISessionController", list.get(0));
            if (args.length == 2 && args[0].equals("seek")) {
                if (session != null) seek(session, Long.parseLong(args[1]));
                return;
            }
            System.out.println(session == null ? "N" : describe(session));
            if (System.out.checkError()) return; // The phone has gone away.
            Thread.sleep(2000);
        }
    }

    private static String describe(Object session) throws Exception {
        Object state = call(session, "getPlaybackState");
        Object data = call(session, "getMetadata");
        if (state == null) return "N";
        int playing = (Integer) call(state, "getState");
        float speed = (Float) call(state, "getPlaybackSpeed");
        long position = (Long) call(state, "getPosition");
        if (playing == 3) {
            Object now = Class.forName("android.os.SystemClock")
                    .getMethod("elapsedRealtime").invoke(null);
            position += (long) (((Long) now - (Long) call(state, "getLastPositionUpdateTime")) * speed);
        }
        long length = 0;
        Object title = null;
        if (data != null) {
            length = (Long) data.getClass().getMethod("getLong", String.class)
                    .invoke(data, "android.media.metadata.DURATION");
            title = data.getClass().getMethod("getString", String.class)
                    .invoke(data, "android.media.metadata.TITLE");
        }
        String name = title == null ? "" : title.toString().replaceAll("[\\t\\r\\n]", " ");
        return "M\t" + playing + "\t" + position + "\t" + speed + "\t" + length + "\t"
                + call(session, "getPackageName") + "\t" + name;
    }

    private static void seek(Object session, long to) throws Exception {
        for (Method m : session.getClass().getMethods()) {
            if (!m.getName().equals("seekTo")) continue;
            Class<?>[] types = m.getParameterTypes();
            Object[] values = new Object[types.length];
            for (int i = 0; i < types.length; i++) {
                if (types[i] == String.class) values[i] = "com.android.shell";
                else if (types[i] == long.class) values[i] = to;
            }
            m.invoke(session, values);
            return;
        }
    }

    private static Object wrap(String type, Object binder) throws Exception {
        return Class.forName(type + "$Stub")
                .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
    }

    private static Object call(Object target, String name) throws Exception {
        return target.getClass().getMethod(name).invoke(target);
    }
}
