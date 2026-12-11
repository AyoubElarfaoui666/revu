package org.rivu.app;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.Charset;

public final class UrlCharsetCompat {
    private UrlCharsetCompat() {}

    public static String encode(String value, Charset charset) throws UnsupportedEncodingException {
        return URLEncoder.encode(value, charset.name());
    }

    public static String decode(String value, Charset charset) throws UnsupportedEncodingException {
        return URLDecoder.decode(value, charset.name());
    }
}
