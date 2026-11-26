package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.elem.NArrayElement;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NObjectElement;
import net.thevpc.nuts.elem.NPairElement;
import net.thevpc.nuts.io.NPath;

import java.util.*;

/**
 * Configuration of a source scan. It can be built from CLI options or read from a {@code noapi-scan}
 * JSON/TSON document.
 */
public class ScanConfig {

    public final List<String> sources = new ArrayList<>();
    /** Extra roots used only to resolve DTO/type references; controllers there are not scanned. */
    public final List<String> schemaSources = new ArrayList<>();
    public final List<String> includes = new ArrayList<>();
    public final List<String> excludes = new ArrayList<>();
    public final LinkedHashMap<String, List<String>> groups = new LinkedHashMap<>();
    public final List<String> servers = new ArrayList<>();
    public final Map<String, String> text = new LinkedHashMap<>();
    public final Map<String, OperationOverride> overrides = new LinkedHashMap<>();
    public String title;
    public String version;
    public String description;
    public String documentId;
    public String lock;
    public String securityScheme = "bearerAuth";
    public boolean includeHidden;

    public ScanConfig() {
    }

    public ScanConfig addSource(String source) {
        if (source != null && !source.trim().isEmpty() && !sources.contains(source)) {
            sources.add(source);
        }
        return this;
    }

    public ScanConfig addSchemaSource(String source) {
        if (source != null && !source.trim().isEmpty() && !schemaSources.contains(source)) {
            schemaSources.add(source);
        }
        return this;
    }

    public ScanConfig addInclude(String pattern) {
        if (pattern != null && !pattern.trim().isEmpty()) {
            includes.add(pattern);
        }
        return this;
    }

    public ScanConfig addExclude(String pattern) {
        if (pattern != null && !pattern.trim().isEmpty()) {
            excludes.add(pattern);
        }
        return this;
    }

    public ScanConfig addGroup(String name, String pattern) {
        if (name != null && pattern != null) {
            groups.computeIfAbsent(name, k -> new ArrayList<>()).add(pattern);
        }
        return this;
    }

    public ScanConfig addServer(String server) {
        if (server != null && !server.trim().isEmpty()) {
            servers.add(server);
        }
        return this;
    }

    public static ScanConfig read(NPath path) {
        NElement e = net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats.read(path,
                net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats.detect(path, null));
        return read(e, path.parent());
    }

    public static ScanConfig read(NElement e, NPath baseDir) {
        ScanConfig c = new ScanConfig();
        NObjectElement root = e == null ? null : e.asObject().orNull();
        if (root == null) {
            return c;
        }
        // nested "scan" object is also accepted
        NObjectElement scan = root.getObject("scan").orElse(null);
        NObjectElement src = scan != null ? scan : root;

        for (String s : strings(src.get("sources").orNull())) {
            c.addSource(resolve(baseDir, s));
        }
        for (String s : strings(src.get("schema-sources").orNull())) {
            c.addSchemaSource(resolve(baseDir, s));
        }
        for (String s : strings(src.get("type-sources").orNull())) {
            c.addSchemaSource(resolve(baseDir, s));
        }
        // "sources" may be an array of objects {path: ...}
        NArrayElement sourcesArray = src.getArray("sources").orElse(null);
        if (sourcesArray != null) {
            for (NElement item : sourcesArray) {
                NObjectElement o = item.asObject().orNull();
                if (o != null) {
                    String p = o.getStringValue("path").orNull();
                    if (p != null) {
                        c.addSource(resolve(baseDir, p));
                    }
                }
            }
        }
        // a compact form: scan: ["path", ...]
        NElement scanArray = root.get("scan").orNull();
        if (scanArray != null && scanArray.asArray().isPresent()) {
            for (NElement item : scanArray.asArray().get()) {
                String s = item.asStringValue().orNull();
                if (s == null) {
                    NObjectElement o = item.asObject().orNull();
                    s = o == null ? null : o.getStringValue("path").orNull();
                }
                if (s != null) {
                    c.addSource(resolve(baseDir, s));
                }
            }
        }
        for (String s : strings(src.get("include").orNull())) {
            c.addInclude(s);
        }
        for (String s : strings(src.get("includes").orNull())) {
            c.addInclude(s);
        }
        for (String s : strings(src.get("exclude").orNull())) {
            c.addExclude(s);
        }
        for (String s : strings(src.get("excludes").orNull())) {
            c.addExclude(s);
        }
        NObjectElement groupsObj = src.getObject("groups").orElse(null);
        if (groupsObj != null) {
            for (NPairElement pair : groupsObj.pairs()) {
                String name = pair.key().asStringValue().orElse(String.valueOf(pair.key()));
                for (String p : strings(pair.value())) {
                    c.addGroup(name, p);
                }
            }
        }
        NObjectElement textObj = src.getObject("text").orElse(null);
        if (textObj != null) {
            for (NPairElement pair : textObj.pairs()) {
                String key = pair.key().asStringValue().orElse(String.valueOf(pair.key()));
                String value = pair.value().asStringValue().orNull();
                if (value != null) {
                    c.text.put(key, value);
                }
            }
        }
        NObjectElement overridesObj = src.getObject("overrides").orElse(null);
        if (overridesObj != null) {
            for (NPairElement pair : overridesObj.pairs()) {
                String key = pair.key().asStringValue().orElse(String.valueOf(pair.key()));
                NObjectElement o = pair.value().asObject().orNull();
                if (o == null) {
                    continue;
                }
                OperationOverride ov = new OperationOverride();
                ov.summary = o.getStringValue("summary").orNull();
                ov.description = o.getStringValue("description").orNull();
                ov.group = o.getStringValue("group").orNull();
                ov.hidden = o.getBooleanValue("hidden").orNull();
                c.overrides.put(key, ov);
            }
        }
        NObjectElement info = src.getObject("info").orElse(null);
        String title = src.getStringValue("title").orNull();
        String version = src.getStringValue("version").orNull();
        String description = src.getStringValue("description").orNull();
        String documentId = src.getStringValue("document-id").orNull();
        if (documentId == null) {
            documentId = src.getStringValue("openapi-document-id").orNull();
        }
        String lock = src.getStringValue("lock").orNull();
        if (lock == null) {
            lock = src.getStringValue("lock-file").orNull();
        }
        if (info != null) {
            title = ApiBuilder.firstNonBlank(title, info.getStringValue("title").orNull());
            version = ApiBuilder.firstNonBlank(version, info.getStringValue("version").orNull());
            description = ApiBuilder.firstNonBlank(description, info.getStringValue("description").orNull());
            documentId = ApiBuilder.firstNonBlank(documentId, info.getStringValue("document-id").orNull());
        }
        c.title = title;
        c.version = version;
        c.description = description;
        c.documentId = documentId;
        c.lock = lock;
        String sec = src.getStringValue("security-scheme").orNull();
        if (sec != null) {
            c.securityScheme = sec;
        }
        Boolean hidden = src.getBooleanValue("include-hidden").orNull();
        if (hidden != null) {
            c.includeHidden = hidden;
        }
        for (String s : strings(src.get("servers").orNull())) {
            c.addServer(s);
        }
        NArrayElement serversArray = src.getArray("servers").orElse(null);
        if (serversArray != null) {
            for (NElement item : serversArray) {
                String s = item.asStringValue().orNull();
                if (s == null) {
                    NObjectElement o = item.asObject().orNull();
                    s = o == null ? null : o.getStringValue("url").orNull();
                }
                if (s != null) {
                    c.addServer(s);
                }
            }
        }
        return c;
    }

    private static String resolve(NPath baseDir, String path) {
        if (path == null) {
            return null;
        }
        NPath p = NPath.of(path);
        if (!p.isAbsolute() && baseDir != null) {
            p = baseDir.resolve(path);
        }
        return p.normalize().toAbsolute().toString();
    }

    private static List<String> strings(NElement e) {
        List<String> all = new ArrayList<>();
        if (e == null) {
            return all;
        }
        String s = e.asStringValue().orNull();
        if (s != null) {
            all.add(s);
            return all;
        }
        NArrayElement a = e.asArray().orNull();
        if (a != null) {
            for (NElement item : a) {
                String v = item.asStringValue().orNull();
                if (v != null) {
                    all.add(v);
                }
            }
        }
        return all;
    }

    public ScanFilters filters() {
        return new ScanFilters(includes, excludes, groups);
    }

    public ScanConfig merge(ScanConfig other) {
        if (other == null) {
            return this;
        }
        for (String s : other.sources) {
            if (!sources.contains(s)) {
                sources.add(s);
            }
        }
        for (String s : other.schemaSources) {
            addSchemaSource(s);
        }
        for (String s : other.includes) {
            if (!includes.contains(s)) {
                includes.add(s);
            }
        }
        for (String s : other.excludes) {
            if (!excludes.contains(s)) {
                excludes.add(s);
            }
        }
        for (Map.Entry<String, List<String>> e : other.groups.entrySet()) {
            List<String> list = groups.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
            for (String p : e.getValue()) {
                if (!list.contains(p)) {
                    list.add(p);
                }
            }
        }
        for (String s : other.servers) {
            if (!servers.contains(s)) {
                servers.add(s);
            }
        }
        title = ApiBuilder.firstNonBlank(other.title, title);
        version = ApiBuilder.firstNonBlank(other.version, version);
        description = ApiBuilder.firstNonBlank(other.description, description);
        documentId = ApiBuilder.firstNonBlank(other.documentId, documentId);
        lock = ApiBuilder.firstNonBlank(other.lock, lock);
        if (other.securityScheme != null) {
            securityScheme = other.securityScheme;
        }
        includeHidden = includeHidden || other.includeHidden;
        for (Map.Entry<String, String> e : other.text.entrySet()) {
            text.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, OperationOverride> e : other.overrides.entrySet()) {
            overrides.put(e.getKey(), e.getValue());
        }
        return this;
    }

    public String applyText(String s) {
        if (s == null || text.isEmpty()) {
            return s;
        }
        String out = s;
        for (Map.Entry<String, String> e : text.entrySet()) {
            out = out.replace("${" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    public OperationOverride overrideFor(String... keys) {
        if (keys != null) {
            for (String key : keys) {
                if (key != null) {
                    OperationOverride o = overrides.get(key);
                    if (o != null) {
                        return o;
                    }
                }
            }
        }
        return null;
    }

    public static class OperationOverride {
        public String summary;
        public String description;
        public String group;
        public Boolean hidden;
    }
}
