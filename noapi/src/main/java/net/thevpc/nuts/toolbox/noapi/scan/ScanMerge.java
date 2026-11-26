package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.elem.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Merge of a freshly scanned document with an existing materialized document.
 *
 * <p>The existing operation/schema wins when it exists: this is intentionally conservative, so that
 * hand-written summaries, descriptions, examples and extra operations are not lost by a refresh.
 * New scanned operations and schemas are added; existing paths/methods/schemas that are no longer
 * produced are kept (delete them manually, or regenerate without {@code --merge}).</p>
 */
public final class ScanMerge {

    private ScanMerge() {
    }

    public static NElement merge(NElement existing, NElement scanned) {
        if (existing == null) {
            return scanned;
        }
        NObjectElement e = existing.asObject().orNull();
        NObjectElement s = scanned == null ? null : scanned.asObject().orNull();
        if (e == null) {
            return scanned;
        }
        if (s == null) {
            return existing;
        }
        NObjectElementBuilder out = ApiBuilder.obj();
        for (NPairElement p : s.pairs()) {
            String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
            switch (key) {
                case "openapi":
                case "info":
                case "custom":
                case "servers":
                case "tags":
                case "security":
                case "externalDocs":
                    out.add(key, e.get(key).orElse(p.value()));
                    break;
                case "paths":
                    out.add(key, mergePaths(e.getObject("paths").orElse(NObjectElement.ofEmpty()),
                            p.value().asObject().orElse(NObjectElement.ofEmpty())));
                    break;
                case "components":
                    out.add(key, mergeComponents(e.getObject("components").orElse(NObjectElement.ofEmpty()),
                            p.value().asObject().orElse(NObjectElement.ofEmpty())));
                    break;
                default:
                    out.add(key, p.value());
                    break;
            }
        }
        for (NPairElement p : e.pairs()) {
            String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
            if (!s.get(key).isPresent()) {
                out.add(key, p.value());
            }
        }
        return out.build();
    }

    private static NElement mergePaths(NObjectElement existing, NObjectElement scanned) {
        LinkedHashMap<String, NObjectElement> all = new LinkedHashMap<>();
        for (NPairElement p : scanned.pairs()) {
            all.put(p.key().asStringValue().orElse(String.valueOf(p.key())),
                    p.value().asObject().orElse(NObjectElement.ofEmpty()));
        }
        for (NPairElement p : existing.pairs()) {
            String path = p.key().asStringValue().orElse(String.valueOf(p.key()));
            NObjectElement oldPath = p.value().asObject().orElse(NObjectElement.ofEmpty());
            NObjectElement newPath = all.get(path);
            if (newPath == null) {
                all.put(path, oldPath);
                continue;
            }
            NObjectElementBuilder merged = ApiBuilder.obj();
            for (NPairElement m : newPath.pairs()) {
                merged.add(m.key(), m.value());
            }
            for (NPairElement m : oldPath.pairs()) {
                String k = m.key().asStringValue().orElse(String.valueOf(m.key()));
                NElement oldVal = m.value();
                NElement newVal = newPath.get(k).orNull();
                if (newVal != null && newVal.asObject().isPresent() && oldVal.asObject().isPresent()
                        && isHttpMethod(k)) {
                    merged.set(k, mergeOperation(oldVal.asObject().get(), newVal.asObject().get()));
                } else {
                    merged.set(k, oldVal);
                }
            }
            all.put(path, merged.build());
        }
        NObjectElementBuilder out = ApiBuilder.obj();
        for (Map.Entry<String, NObjectElement> e : all.entrySet()) {
            out.add(e.getKey(), e.getValue());
        }
        return out.build();
    }

    private static NElement mergeOperation(NObjectElement existing, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        for (NPairElement p : existing.pairs()) {
            out.add(p.key(), p.value());
        }
        // keep the scan traceability even when the hand-written operation wins
        if (!existing.get("x-source").isPresent() && scanned.get("x-source").isPresent()) {
            out.add("x-source", scanned.get("x-source").get());
        }
        return out.build();
    }

    private static NElement mergeComponents(NObjectElement existing, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        for (NPairElement p : scanned.pairs()) {
            String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
            NElement oldVal = existing.get(key).orNull();
            if (oldVal != null && oldVal.asObject().isPresent() && p.value().asObject().isPresent()) {
                out.add(key, mergeNamedComponent(oldVal.asObject().get(), p.value().asObject().get()));
            } else {
                out.add(p.key(), p.value());
            }
        }
        for (NPairElement p : existing.pairs()) {
            String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
            if (!scanned.get(key).isPresent()) {
                out.add(p.key(), p.value());
            }
        }
        return out.build();
    }

    private static NElement mergeNamedComponent(NObjectElement existing, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        for (NPairElement p : scanned.pairs()) {
            String name = p.key().asStringValue().orElse(String.valueOf(p.key()));
            out.set(name, existing.get(name).orElse(p.value()));
        }
        for (NPairElement p : existing.pairs()) {
            String name = p.key().asStringValue().orElse(String.valueOf(p.key()));
            if (!scanned.get(name).isPresent()) {
                out.add(p.key(), p.value());
            }
        }
        return out.build();
    }

    private static boolean isHttpMethod(String s) {
        return "get".equalsIgnoreCase(s) || "post".equalsIgnoreCase(s) || "put".equalsIgnoreCase(s)
                || "delete".equalsIgnoreCase(s) || "patch".equalsIgnoreCase(s)
                || "head".equalsIgnoreCase(s) || "options".equalsIgnoreCase(s) || "trace".equalsIgnoreCase(s);
    }
}
