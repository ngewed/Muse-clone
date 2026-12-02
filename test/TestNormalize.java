import com.ngewed.musangapi.MainActivity;
import java.lang.reflect.Method;
public class TestNormalize {
    static void check(String in, String want) throws Exception {
        Method m = MainActivity.class.getDeclaredMethod("normalizeAddress", String.class);
        m.setAccessible(true);
        String got = (String) m.invoke(null, in);
        if (!want.equals(got)) throw new AssertionError("normalizeAddress(" + in + ") = " + got + ", want " + want);
        System.out.println("OK  " + in + " -> " + got);
    }
    public static void main(String[] a) throws Exception {
        check("127.0.0.1:18610", "127.0.0.1:18610");
        check("http://127.0.0.1:18610/chat", "127.0.0.1:18610");
        check("https://192.168.1.5:18610/", "192.168.1.5:18610");
        check("  10.0.0.2:18610  ", "10.0.0.2:18610");
        check("http://myvps.example.com:18610/chat/", "myvps.example.com:18610");
        System.out.println("ALL 5 TESTS PASSED");
    }
}
