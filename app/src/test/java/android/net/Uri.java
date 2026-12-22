package android.net;

/**
 * A fake of Android's Uri for the unit tests, which run without Android: the android.jar they see only has methods
 * that return null, and code under test that builds an address when it loads (Feeds) needs a real object back.
 */
public class Uri {
    private final String text;

    private Uri(String text) {
        this.text = text;
    }

    public static Uri parse(String text) {
        return new Uri(text);
    }

    public static Uri withAppendedPath(Uri base, String path) {
        return new Uri(base.text + "/" + path);
    }

    @Override
    public String toString() {
        return text;
    }
}
