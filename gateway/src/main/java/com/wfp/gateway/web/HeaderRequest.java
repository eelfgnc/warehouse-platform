package com.wfp.gateway.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** A request whose headers are partly hidden and partly replaced (header names are case-insensitive). */
final class HeaderRequest extends HttpServletRequestWrapper {

    private final Set<String> hidden;
    private final Map<String, String> replaced;

    /** @param hidden lower-case names to remove; @param replaced lower-case name to the only value to expose */
    HeaderRequest(HttpServletRequest request, Set<String> hidden, Map<String, String> replaced) {
        super(request);
        this.hidden = hidden;
        this.replaced = replaced;
    }

    @Override
    public String getHeader(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (replaced.containsKey(key)) {
            return replaced.get(key);
        }
        return hidden.contains(key) ? null : super.getHeader(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        if (replaced.containsKey(key)) {
            return Collections.enumeration(List.of(replaced.get(key)));
        }
        return hidden.contains(key) ? Collections.emptyEnumeration() : super.getHeaders(name);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        Set<String> names = new LinkedHashSet<>();
        for (String n : Collections.list(super.getHeaderNames())) {
            if (!hidden.contains(n.toLowerCase(Locale.ROOT)) && !replaced.containsKey(n.toLowerCase(Locale.ROOT))) {
                names.add(n);
            }
        }
        names.addAll(replaced.keySet());
        return Collections.enumeration(names);
    }
}
