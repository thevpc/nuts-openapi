package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.io.NPathExtensionType;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiConversion;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Runtime integration of the source scanner: a document may declare
 * {@code custom.apis: { scan: [...] } } and the scanner runs before the model is built.
 */
public final class ApiScanSupport {

    private ApiScanSupport() {
    }

    public static class Result {
        public final NElement document;
        public final ScanDiagnostics diagnostics;
        public final int operationCount;
        public final NPath lockFile;
        public final boolean lockWritten;

        Result(NElement document, ScanDiagnostics diagnostics, int operationCount) {
            this(document, diagnostics, operationCount, null, false);
        }

        Result(NElement document, ScanDiagnostics diagnostics, int operationCount,
               NPath lockFile, boolean lockWritten) {
            this.document = document;
            this.diagnostics = diagnostics;
            this.operationCount = operationCount;
            this.lockFile = lockFile;
            this.lockWritten = lockWritten;
        }
    }

    public static boolean hasScan(NElement api) {
        return findApis(api) != null;
    }

    public static ScanConfig configOf(NElement document, NPath baseDir) {
        NElement apis = findApis(document);
        return apis == null ? null : readConfig(apis, baseDir);
    }

    public static Result apply(NElement api, NPath sourceFile, boolean strict) {
        return apply(api, sourceFile, strict, null, false, false);
    }

    public static Result apply(NElement api, NPath sourceFile, boolean strict,
                               String lockPath, boolean lock, boolean check) {
        NElement apis = findApis(api);
        if (apis == null) {
            if (lock || check) {
                throw new IllegalStateException("no 'apis' scan section found in " + sourceFile);
            }
            return new Result(api, new ScanDiagnostics(), 0);
        }
        NPath baseDir = sourceFile == null ? null : sourceFile.parent();
        ScanConfig cfg = readConfig(apis, baseDir);
        ScanDiagnostics diagnostics = new ScanDiagnostics();
        if (cfg.sources.isEmpty()) {
            if (lock || check) {
                throw new IllegalStateException("scan has no sources");
            }
            return new Result(api, diagnostics, 0);
        }
        ScanEngine engine = new ScanEngine(cfg, diagnostics);
        ScanEngine.ScanResult scan = engine.scan();
        if (scan.document() == null) {
            return new Result(api, diagnostics, 0);
        }
        NElement merged = merge(api, scan.document());
        NPath lockFile = resolveLock(sourceFile, lockPath != null ? lockPath : cfg.lock, baseDir);
        if (check) {
            if (lockFile == null || !lockFile.exists()) {
                throw new IllegalStateException("scan lock not found"
                        + (lockFile == null ? "" : ": " + lockFile)
                        + " (run with --lock to create it)");
            }
            NElement locked = NoApiConversion.readModel(lockFile,
                    NoApiFormats.detect(lockFile, null), NoApiConversion.Kind.API);
            String diff = net.thevpc.nuts.toolbox.noapi.convert.NoApiTreeComparator.diff(
                    net.thevpc.nuts.toolbox.noapi.convert.NoApiCanonicalizer.canonicalize(locked),
                    net.thevpc.nuts.toolbox.noapi.convert.NoApiCanonicalizer.canonicalize(merged), "$");
            if (diff != null) {
                throw new IllegalStateException("scan lock drift for " + lockFile
                        + ": " + diff + " (run with --lock to refresh)");
            }
        }
        boolean lockWritten = false;
        if (lock && lockFile != null) {
            NoApiFormat format = NoApiFormats.byExtension(lockFile.name());
            if (format == null) {
                format = NoApiFormat.JSON;
            }
            NoApiConversion.Result converted = NoApiConversion.convert(
                    merged, NoApiConversion.Kind.API, format, true);
            lockFile.mkParentDirs();
            lockFile.writeString(converted.text());
            lockWritten = true;
        }
        return new Result(merged, diagnostics, scan.operationCount(), lockFile, lockWritten);
    }

    private static NPath resolveLock(NPath sourceFile, String lockPath, NPath baseDir) {
        if (lockPath != null && !lockPath.trim().isEmpty()) {
            NPath p = NPath.of(lockPath.trim());
            if (!p.isAbsolute() && baseDir != null) {
                p = baseDir.resolve(lockPath.trim());
            }
            return p.normalize().toAbsolute();
        }
        if (sourceFile == null) {
            return null;
        }
        String base = sourceFile.nameParts(NPathExtensionType.SMART).baseName();
        if (base.endsWith(".api")) {
            base = base.substring(0, base.length() - 4);
        }
        return sourceFile.resolveSibling(base + ".lock.json");
    }

    private static NElement findApis(NElement api) {
        if (api == null) {
            return null;
        }
        NObjectElement root = api.asObject().orNull();
        if (root == null) {
            return null;
        }
        NElement apis = root.getByPath("custom", "apis").orNull();
        if (apis == null) {
            apis = root.get("apis").orNull();
        }
        if (apis == null) {
            apis = root.get("apis-scan").orNull();
        }
        return apis;
    }

    private static ScanConfig readConfig(NElement apis, NPath baseDir) {
        ScanConfig cfg;
        NObjectElement o = apis.asObject().orNull();
        if (o != null) {
            cfg = ScanConfig.read(apis, baseDir);
            NElement scan = o.get("scan").orNull();
            if (scan != null && scan.asArray().isPresent()) {
                addArraySources(cfg, scan.asArray().get(), baseDir);
            }
        } else {
            cfg = new ScanConfig();
            NArrayElement a = apis.asArray().orNull();
            if (a != null) {
                addArraySources(cfg, a, baseDir);
            }
        }
        return cfg;
    }

    private static void addArraySources(ScanConfig cfg, NArrayElement a, NPath baseDir) {
        for (NElement item : a) {
            String s = item.asStringValue().orNull();
            if (s == null) {
                NObjectElement io = item.asObject().orNull();
                s = io == null ? null : io.getStringValue("path").orNull();
            }
            if (s != null) {
                NPath p = NPath.of(s);
                if (!p.isAbsolute() && baseDir != null) {
                    p = baseDir.resolve(s);
                }
                cfg.addSource(p.normalize().toAbsolute().toString());
            }
        }
    }

    /**
     * Merge the scanned document with the hand-written one. The hand-written document wins for
     * operations, schemas, info and custom sections; scanned operations and schemas fill the gaps.
     */
    public static NElement merge(NElement base, NElement scanned) {
        if (base == null) {
            return scanned;
        }
        NObjectElement b = base.asObject().orNull();
        if (b == null) {
            return scanned;
        }
        NObjectElement s = scanned == null ? null : scanned.asObject().orNull();
        NObjectElementBuilder out = ApiBuilder.obj();
        out.add("openapi", first(b, s, "openapi", "3.0.0"));
        out.add("info", mergeObjects(
                b.getObject("info").orElse(NObjectElement.ofEmpty()),
                s == null ? null : s.getObject("info").orNull()));
        NElement servers = mergeArray(b.get("servers").orNull(), s == null ? null : s.get("servers").orNull());
        if (servers != null) {
            out.add("servers", servers);
        }
        NElement tags = mergeArray(b.get("tags").orNull(), s == null ? null : s.get("tags").orNull());
        if (tags != null) {
            out.add("tags", tags);
        }
        out.add("paths", mergePaths(b.getObject("paths").orNull(),
                s == null ? null : s.getObject("paths").orNull()));
        out.add("components", mergeComponents(b.getObject("components").orNull(),
                s == null ? null : s.getObject("components").orNull()));
        NElement custom = b.get("custom").orNull();
        if (custom == null && s != null) {
            custom = s.get("custom").orNull();
        }
        out.add("custom", ensureDocumentId(custom, b, s));
        return out.build();
    }

    private static NElement ensureDocumentId(NElement custom, NObjectElement base, NObjectElement scanned) {
        NObjectElementBuilder cb = ApiBuilder.obj();
        String id = null;
        if (custom != null && custom.asObject().isPresent()) {
            for (NPairElement p : custom.asObject().get().pairs()) {
                cb.add(p.key(), p.value());
                if ("openapi-document-id".equals(p.key().asStringValue().orElse(null))) {
                    id = p.value().asStringValue().orNull();
                }
            }
        }
        if (id == null && scanned != null) {
            NElement scEl = scanned.get("custom").orNull();
            NObjectElement sc = scEl == null ? null : scEl.asObject().orNull();
            if (sc != null) {
                id = sc.getStringValue("openapi-document-id").orNull();
            }
        }
        if (id == null) {
            String title = base.getObject("info").orElse(NObjectElement.ofEmpty())
                    .getStringValue("title").orNull();
            id = slug(title == null ? "api" : title);
        }
        cb.set("openapi-document-id", id);
        return cb.build();
    }

    private static String slug(String s) {
        String v = s == null ? "api" : s.toLowerCase().replaceAll("[^a-z0-9]+", "-");
        v = v.replaceAll("^-+|-+$", "");
        return v.isEmpty() ? "api" : v;
    }

    private static NElement first(NObjectElement b, NObjectElement s, String key, String def) {
        NElement e = b.get(key).orNull();
        if (e == null && s != null) {
            e = s.get(key).orNull();
        }
        return e == null ? ApiBuilder.str(def) : e;
    }

    private static NElement mergeObjects(NObjectElement base, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        if (scanned != null) {
            for (NPairElement p : scanned.pairs()) {
                out.add(p.key(), p.value());
            }
        }
        if (base != null) {
            for (NPairElement p : base.pairs()) {
                out.set(p.key().asStringValue().orElse(String.valueOf(p.key())), p.value());
            }
        }
        return out.build();
    }

    private static NElement mergeArray(NElement a, NElement b) {
        NArrayElementBuilder out = ApiBuilder.arr();
        if (a != null && a.asArray().isPresent()) {
            for (NElement e : a.asArray().get()) {
                out.add(e);
            }
        }
        if (b != null && b.asArray().isPresent()) {
            for (NElement e : b.asArray().get()) {
                out.add(e);
            }
        }
        return out.size() == 0 ? null : out.build();
    }

    private static NElement mergePaths(NObjectElement base, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        LinkedHashMap<String, NObjectElement> all = new LinkedHashMap<>();
        if (scanned != null) {
            for (NPairElement p : scanned.pairs()) {
                NObjectElement o = p.value().asObject().orNull();
                if (o != null) {
                    all.put(p.key().asStringValue().orElse(String.valueOf(p.key())), o);
                }
            }
        }
        if (base != null) {
            for (NPairElement p : base.pairs()) {
                String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
                NObjectElement basePath = p.value().asObject().orNull();
                NObjectElement scanPath = all.get(key);
                if (basePath == null) {
                    out.add(p.key(), p.value());
                    continue;
                }
                NObjectElementBuilder mergedPath = ApiBuilder.obj();
                if (scanPath != null) {
                    for (NPairElement op : scanPath.pairs()) {
                        mergedPath.add(op.key(), op.value());
                    }
                }
                for (NPairElement op : basePath.pairs()) {
                    mergedPath.set(op.key().asStringValue().orElse(String.valueOf(op.key())), op.value());
                }
                all.put(key, mergedPath.build());
            }
        }
        for (Map.Entry<String, NObjectElement> e : all.entrySet()) {
            out.add(e.getKey(), e.getValue());
        }
        return out.build();
    }

    private static NElement mergeComponents(NObjectElement base, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        if (scanned == null && base == null) {
            return out.build();
        }
        NObjectElement bs = base == null ? NObjectElement.ofEmpty() : base;
        NObjectElement ss = scanned == null ? NObjectElement.ofEmpty() : scanned;
        for (NPairElement p : ss.pairs()) {
            out.add(p.key(), p.value());
        }
        for (NPairElement p : bs.pairs()) {
            String key = p.key().asStringValue().orElse(String.valueOf(p.key()));
            NElement scanVal = ss.get(key).orNull();
            if ("schemas".equals(key) && scanVal != null && scanVal.asObject().isPresent()
                    && p.value().asObject().isPresent()) {
                out.set(key, mergeSchemas(p.value().asObject().get(), scanVal.asObject().get()));
            } else {
                out.set(key, p.value());
            }
        }
        return out.build();
    }

    private static NElement mergeSchemas(NObjectElement base, NObjectElement scanned) {
        NObjectElementBuilder out = ApiBuilder.obj();
        for (NPairElement p : scanned.pairs()) {
            out.add(p.key(), p.value());
        }
        for (NPairElement p : base.pairs()) {
            out.set(p.key().asStringValue().orElse(String.valueOf(p.key())), p.value());
        }
        return out.build();
    }
}
