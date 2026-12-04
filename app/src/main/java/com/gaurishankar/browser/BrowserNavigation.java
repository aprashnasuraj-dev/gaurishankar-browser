package com.gaurishankar.browser;

import android.net.Uri;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** HTTPS-first address/search resolution with an explicit external-scheme boundary. */
public final class BrowserNavigation {
    private BrowserNavigation() {}

    public static String resolve(String raw, String searchTemplate) {
        String input = raw == null ? "" : raw.trim();
        if (input.isEmpty()) return "about:blank";
        if (input.indexOf('\u0000') >= 0 || input.indexOf('\n') >= 0 || input.indexOf('\r') >= 0) return "about:blank";
        Uri uri = Uri.parse(input);
        String scheme = uri.getScheme();
        if (scheme != null) {
            String lower = scheme.toLowerCase(Locale.ROOT);
            if (lower.equals("http") || lower.equals("https") || lower.equals("about") || lower.equals("data")) return input;
            // The caller must resolve custom schemes through an Android intent.
            return input;
        }
        if (input.matches("[A-Za-z0-9][A-Za-z0-9.-]*\\.[A-Za-z]{2,}(:[0-9]{1,5})?([/?#].*)?")) return "https://" + input;
        String template = (searchTemplate == null || searchTemplate.isEmpty()) ? "https://www.google.com/search?q=%s" : searchTemplate;
        return String.format(Locale.ROOT, template, URLEncoder.encode(input, StandardCharsets.UTF_8));
    }

    public static boolean isExternalScheme(String url) {
        String scheme = Uri.parse(url == null ? "" : url).getScheme();
        if (scheme == null) return false;
        String lower = scheme.toLowerCase(Locale.ROOT);
        return !(lower.equals("http") || lower.equals("https") || lower.equals("about") || lower.equals("data"));
    }
}
