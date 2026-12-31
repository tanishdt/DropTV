import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

/** Runs on the TV. Reads one Android key code per line and presses it at once. */
public class Helper {
    public static void main(String[] args) throws Exception {
        Class<?> manager = Class.forName("android.hardware.input.InputManager");
        Object input = manager.getMethod("getInstance").invoke(null);
        Class<?> event = Class.forName("android.view.InputEvent");
        Method inject = manager.getMethod("injectInputEvent", event, int.class);
        Method uptime = Class.forName("android.os.SystemClock").getMethod("uptimeMillis");
        java.lang.reflect.Constructor<?> key = Class.forName("android.view.KeyEvent").getConstructor(
                long.class, long.class, int.class, int.class, int.class,
                int.class, int.class, int.class, int.class, int.class);

        System.out.println("ready");
        BufferedReader lines = new BufferedReader(new InputStreamReader(System.in));
        String line;
        while ((line = lines.readLine()) != null) {
            if (!line.trim().matches("\\d{1,3}")) continue;
            int code = Integer.parseInt(line.trim());
            long now = (Long) uptime.invoke(null);
            // Action 0 is key down, 1 is key up. 0x101 is the keyboard input source.
            for (int action = 0; action <= 1; action++) {
                inject.invoke(input, key.newInstance(now, now, action, code, 0, 0, -1, 0, 0, 0x101), 0);
            }
        }
    }
}
