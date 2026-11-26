package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiConversion;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementation of {@code noapi import}: scans Spring controllers and writes an OpenAPI document
 * that the normal PDF pipeline can consume.
 */
public final class NoapiImportCommand {

    private NoapiImportCommand() {
    }

    public static class Options {
        private String input;
        private String config;
        private String output;
        private String format;
        private String title;
        private String version;
        private String documentId;
        private String securityScheme;
        private final List<String> sources = new ArrayList<>();
        private final List<String> schemaSources = new ArrayList<>();
        private final List<String> includes = new ArrayList<>();
        private final List<String> excludes = new ArrayList<>();
        private final Map<String, List<String>> groups = new LinkedHashMap<>();
        private final List<String> servers = new ArrayList<>();
        private boolean condensed = true;
        private boolean force;
        private boolean merge;
        private boolean strict;
        private boolean includeHidden;
        private boolean dryRun;

        public String getInput() {
            return input;
        }

        public Options setInput(String input) {
            this.input = input;
            return this;
        }

        public String getConfig() {
            return config;
        }

        public Options setConfig(String config) {
            this.config = config;
            return this;
        }

        public String getOutput() {
            return output;
        }

        public Options setOutput(String output) {
            this.output = output;
            return this;
        }

        public String getFormat() {
            return format;
        }

        public Options setFormat(String format) {
            this.format = format;
            return this;
        }

        public String getTitle() {
            return title;
        }

        public Options setTitle(String title) {
            this.title = title;
            return this;
        }

        public String getVersion() {
            return version;
        }

        public Options setVersion(String version) {
            this.version = version;
            return this;
        }

        public String getDocumentId() {
            return documentId;
        }

        public Options setDocumentId(String documentId) {
            this.documentId = documentId;
            return this;
        }

        public String getSecurityScheme() {
            return securityScheme;
        }

        public Options setSecurityScheme(String securityScheme) {
            this.securityScheme = securityScheme;
            return this;
        }

        public List<String> getSources() {
            return sources;
        }

        public Options addSource(String source) {
            if (source != null && !source.trim().isEmpty()) {
                sources.add(source);
            }
            return this;
        }

        public List<String> getSchemaSources() {
            return schemaSources;
        }

        public Options addSchemaSource(String source) {
            if (source != null && !source.trim().isEmpty()) {
                schemaSources.add(source);
            }
            return this;
        }

        public List<String> getIncludes() {
            return includes;
        }

        public Options addInclude(String include) {
            if (include != null && !include.trim().isEmpty()) {
                includes.add(include);
            }
            return this;
        }

        public List<String> getExcludes() {
            return excludes;
        }

        public Options addExclude(String exclude) {
            if (exclude != null && !exclude.trim().isEmpty()) {
                excludes.add(exclude);
            }
            return this;
        }

        public Map<String, List<String>> getGroups() {
            return groups;
        }

        public Options addGroup(String name, String pattern) {
            if (name != null && pattern != null) {
                groups.computeIfAbsent(name, k -> new ArrayList<>()).add(pattern);
            }
            return this;
        }

        public List<String> getServers() {
            return servers;
        }

        public Options addServer(String server) {
            if (server != null && !server.trim().isEmpty()) {
                servers.add(server);
            }
            return this;
        }

        public boolean isCondensed() {
            return condensed;
        }

        public Options setCondensed(boolean condensed) {
            this.condensed = condensed;
            return this;
        }

        public boolean isForce() {
            return force;
        }

        public Options setForce(boolean force) {
            this.force = force;
            return this;
        }

        public boolean isMerge() {
            return merge;
        }

        public Options setMerge(boolean merge) {
            this.merge = merge;
            return this;
        }

        public boolean isStrict() {
            return strict;
        }

        public Options setStrict(boolean strict) {
            this.strict = strict;
            return this;
        }

        public boolean isIncludeHidden() {
            return includeHidden;
        }

        public Options setIncludeHidden(boolean includeHidden) {
            this.includeHidden = includeHidden;
            return this;
        }

        public boolean isDryRun() {
            return dryRun;
        }

        public Options setDryRun(boolean dryRun) {
            this.dryRun = dryRun;
            return this;
        }
    }

    public static class Result {
        private final NPath output;
        private final boolean condensed;
        private final String note;
        private final ScanEngine.ScanResult scan;
        private final String text;

        Result(NPath output, boolean condensed, String note, ScanEngine.ScanResult scan, String text) {
            this.output = output;
            this.condensed = condensed;
            this.note = note;
            this.scan = scan;
            this.text = text;
        }

        public NPath output() {
            return output;
        }

        public boolean condensed() {
            return condensed;
        }

        public String note() {
            return note;
        }

        public ScanEngine.ScanResult scan() {
            return scan;
        }

        public String text() {
            return text;
        }
    }

    public static Result run(Options o) {
        ScanConfig config = new ScanConfig();
        NPath input = null;
        if (o.getInput() != null && !o.getInput().trim().isEmpty()) {
            input = NPath.of(o.getInput());
            if (!input.exists()) {
                throw new IllegalArgumentException("input not found: " + o.getInput());
            }
            if (input.isDirectory()) {
                config.addSource(input.toString());
            } else if (input.isRegularFile() && input.name().endsWith(".jar")) {
                config.addSource(input.toString());
            } else if (input.isRegularFile() && !input.name().endsWith(".java")) {
                try {
                    NoApiFormat fmt = NoApiFormats.detect(input, null);
                    NElement e = NoApiFormats.read(input, fmt);
                    ScanConfig fromDoc = ApiScanSupport.configOf(e, input.parent());
                    if (fromDoc != null) {
                        config.merge(fromDoc);
                    } else if (e.asObject().isPresent()
                            && (e.asObject().get().get("sources").isPresent()
                            || e.asObject().get().get("noapi-scan").isPresent()
                            || e.asObject().get().get("scan").isPresent())) {
                        config.merge(ScanConfig.read(e, input.parent()));
                    }
                } catch (RuntimeException ex) {
                    throw new IllegalArgumentException("cannot read scan input " + input + ": " + ex.getMessage(), ex);
                }
            }
        }
        if (o.getConfig() != null && !o.getConfig().trim().isEmpty()) {
            NPath cfg = NPath.of(o.getConfig());
            if (!cfg.exists()) {
                throw new IllegalArgumentException("config not found: " + o.getConfig());
            }
            config.merge(ScanConfig.read(cfg));
        }
        for (String s : o.getSources()) {
            config.addSource(s);
        }
        for (String s : o.getSchemaSources()) {
            config.addSchemaSource(s);
        }
        for (String s : o.getIncludes()) {
            config.addInclude(s);
        }
        for (String s : o.getExcludes()) {
            config.addExclude(s);
        }
        for (Map.Entry<String, List<String>> e : o.getGroups().entrySet()) {
            for (String p : e.getValue()) {
                config.addGroup(e.getKey(), p);
            }
        }
        for (String s : o.getServers()) {
            config.addServer(s);
        }
        config.title = ApiBuilder.firstNonBlank(o.getTitle(), config.title);
        config.version = ApiBuilder.firstNonBlank(o.getVersion(), config.version);
        config.documentId = ApiBuilder.firstNonBlank(o.getDocumentId(), config.documentId);
        config.securityScheme = ApiBuilder.firstNonBlank(o.getSecurityScheme(), config.securityScheme);
        config.includeHidden = config.includeHidden || o.isIncludeHidden();

        if (config.sources.isEmpty()) {
            throw new IllegalArgumentException("no source folder configured (use --source or a scan config)");
        }

        ScanDiagnostics diagnostics = new ScanDiagnostics();
        ScanEngine engine = new ScanEngine(config, diagnostics);
        ScanEngine.ScanResult scan = engine.scan();
        if (scan.document() == null) {
            StringBuilder sb = new StringBuilder();
            diagnostics.printTo(sb);
            throw new IllegalStateException("scan produced no document\n" + sb);
        }
        if (o.isStrict()) {
            NoApiConversion.validateExamples(scan.document(), "scan");
        } else {
            NoApiConversion.validateExamplesWarnOnly(scan.document(), "scan");
        }

        NoApiFormat to = targetFormat(o, input);
        NPath output = outputPath(o, input, to);

        NElement document = scan.document();
        if (o.isMerge() && output.exists()) {
            NoApiFormat existingFormat = NoApiFormats.detect(output, to);
            NElement existing = NoApiConversion.readModel(output, existingFormat, NoApiConversion.Kind.API);
            document = ScanMerge.merge(existing, document);
        }
        NoApiConversion.Result converted = NoApiConversion.convert(document, NoApiConversion.Kind.API, to, o.isCondensed());

        if (!o.isDryRun()) {
            if (output.exists() && !o.isForce() && !o.isMerge()) {
                throw new IllegalStateException("output already exists (use --force to overwrite): " + output);
            }
            output.mkParentDirs();
            output.writeString(converted.text());
        }
        return new Result(output, converted.condensed(), converted.note(), scan, converted.text());
    }

    private static NoApiFormat targetFormat(Options o, NPath input) {
        if (o.getOutput() != null && !o.getOutput().trim().isEmpty()) {
            NoApiFormat byExt = NoApiFormats.byExtension(o.getOutput());
            if (byExt != null) {
                return byExt;
            }
        }
        if (o.getFormat() != null && !o.getFormat().trim().isEmpty()) {
            String f = o.getFormat().trim().toLowerCase();
            if ("json".equals(f)) {
                return NoApiFormat.JSON;
            }
            if ("yaml".equals(f) || "yml".equals(f)) {
                return NoApiFormat.YAML;
            }
            if ("tson".equals(f)) {
                return NoApiFormat.TSON;
            }
        }
        return NoApiFormat.JSON;
    }

    private static NPath outputPath(Options o, NPath input, NoApiFormat to) {
        String ext = to == NoApiFormat.TSON ? ".tson" : (to == NoApiFormat.YAML ? ".yaml" : ".json");
        if (o.getOutput() != null && !o.getOutput().trim().isEmpty()) {
            return NPath.of(o.getOutput()).normalize().toAbsolute();
        }
        NPath dir;
        String base;
        if (input != null && input.isDirectory()) {
            dir = input;
            base = dir.name();
        } else if (input != null) {
            dir = input.parent();
            String n = input.name();
            int dot = n.lastIndexOf('.');
            base = dot > 0 ? n.substring(0, dot) : n;
        } else {
            dir = NPath.ofUserDirectory();
            base = "api";
        }
        return dir.resolve(base + ".api" + ext);
    }
}
