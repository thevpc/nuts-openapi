package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.elem.NArrayElementBuilder;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NObjectElementBuilder;

import java.util.Collection;
import java.util.List;

/**
 * Small helpers used by the source scanner to build OpenAPI trees with the Nuts element API.
 */
public final class ApiBuilder {

    private ApiBuilder() {
    }

    public static NObjectElementBuilder obj() {
        return NObjectElementBuilder.of();
    }

    public static NArrayElementBuilder arr() {
        return NArrayElementBuilder.of();
    }

    public static NElement str(String s) {
        return NElement.ofString(s);
    }

    public static NElement bool(boolean b) {
        return NElement.ofBoolean(b);
    }

    public static NElement integer(int i) {
        return NElement.ofInt(i);
    }

    public static NArrayElementBuilder strings(Collection<String> values) {
        NArrayElementBuilder a = NArrayElementBuilder.of();
        if (values != null) {
            for (String v : values) {
                if (v != null) {
                    a.add(NElement.ofString(v));
                }
            }
        }
        return a;
    }

    public static NArrayElementBuilder elements(List<NElement> values) {
        NArrayElementBuilder a = NArrayElementBuilder.of();
        if (values != null) {
            for (NElement v : values) {
                if (v != null) {
                    a.add(v);
                }
            }
        }
        return a;
    }

    public static void putIfNotBlank(NObjectElementBuilder b, String name, String value) {
        if (value != null && !value.trim().isEmpty()) {
            b.add(name, value);
        }
    }

    public static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    public static String firstNonBlank(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null && !v.trim().isEmpty()) {
                    return v;
                }
            }
        }
        return null;
    }
}
