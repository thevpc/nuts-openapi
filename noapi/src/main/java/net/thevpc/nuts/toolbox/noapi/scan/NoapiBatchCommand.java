package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.NObjectElement;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;
import net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService;

import java.util.*;

/**
 * Generates one document/PDF per module. It discovers {@code protos-module.json} descriptors under
 * a root and keeps only modules that actually contain a {@code ws-rest} layer.
 */
public final class NoapiBatchCommand {

    private NoapiBatchCommand() {
    }

    public static class Options {
        private String root;
        private String outputDir;
        private String config;
        private final List<String> modules = new ArrayList<>();
        private int limit;
        private boolean force;
        private boolean keep;
        private boolean strict;
        private boolean dryRun;
        private String target;

        public String getRoot() {
            return root;
        }

        public Options setRoot(String root) {
            this.root = root;
            return this;
        }

        public String getOutputDir() {
            return outputDir;
        }

        public Options setOutputDir(String outputDir) {
            this.outputDir = outputDir;
            return this;
        }

        public String getConfig() {
            return config;
        }

        public Options setConfig(String config) {
            this.config = config;
            return this;
        }

        public List<String> getModules() {
            return modules;
        }

        public Options addModule(String module) {
            if (module != null && !module.trim().isEmpty()) {
                modules.add(module);
            }
            return this;
        }

        public int getLimit() {
            return limit;
        }

        public Options setLimit(int limit) {
            this.limit = limit;
            return this;
        }

        public boolean isForce() {
            return force;
        }

        public Options setForce(boolean force) {
            this.force = force;
            return this;
        }

        public boolean isKeep() {
            return keep;
        }

        public Options setKeep(boolean keep) {
            this.keep = keep;
            return this;
        }

        public boolean isStrict() {
            return strict;
        }

        public Options setStrict(boolean strict) {
            this.strict = strict;
            return this;
        }

        public boolean isDryRun() {
            return dryRun;
        }

        public Options setDryRun(boolean dryRun) {
            this.dryRun = dryRun;
            return this;
        }

        public String getTarget() {
            return target;
        }

        public Options setTarget(String target) {
            this.target = target;
            return this;
        }
    }

    public static class Result {
        public int total;
        public int generated;
        public int skipped;
        public final List<String> failures = new ArrayList<>();
    }

    public static Result run(NSession session, Options o) {
        Result result = new Result();
        NPath root = NPath.of(o.getRoot()).normalize().toAbsolute();
        if (!root.exists()) {
            throw new IllegalArgumentException("batch root not found: " + o.getRoot());
        }
        NPath outDir = o.getOutputDir() == null || o.getOutputDir().trim().isEmpty()
                ? root.resolve("docs/api") : NPath.of(o.getOutputDir()).normalize().toAbsolute();

        List<NPath> descriptors = root.walk(5)
                .filter(x -> x.isRegularFile() && x.name().equals("protos-module.json"))
                .toList();
        descriptors.sort(Comparator.comparing(NPath::toString));

        for (NPath descriptor : descriptors) {
            NPath moduleDir = descriptor.parent();
            if (!hasWsRest(moduleDir)) {
                continue;
            }
            ModuleInfo info = readModule(descriptor);
            if (!matches(o, moduleDir, info)) {
                continue;
            }
            result.total++;
            if (o.getLimit() > 0 && result.generated >= o.getLimit()) {
                break;
            }
            String id = info.id == null ? moduleDir.name() : info.id;
            String name = id.replaceAll("[^A-Za-z0-9._-]+", "-");
            NPath targetDir = outDir.resolve(name);
            NPath apiFile = targetDir.resolve(name + ".api.json");
            if (o.isDryRun()) {
                session.out().println(NMsg.ofC("would scan %s -> %s", moduleDir, apiFile));
                continue;
            }
            try {
                targetDir.mkParentDirs();
                NoapiImportCommand.Result imported = NoapiImportCommand.run(
                        new NoapiImportCommand.Options()
                                .setInput(moduleDir.toString())
                                .setConfig(o.getConfig())
                                .setOutput(apiFile.toString())
                                .setForce(true)
                                .setStrict(o.isStrict()));
                boolean errors = imported.scan().diagnostics().hasErrors();
                for (ScanDiagnostics.Entry e : imported.scan().diagnostics().entries()) {
                    if (e.getLevel() == ScanDiagnostics.Level.ERROR) {
                        session.err().println(NMsg.ofC("%s", e.toString()));
                    }
                }
                if (errors && o.isStrict()) {
                    result.failures.add(moduleDir + ": scan errors");
                    continue;
                }
                new NOpenAPIService(session).run(apiFile.toString(), o.getTarget(), null,
                        new HashMap<>(), o.isKeep(), null, o.isStrict());
                result.generated++;
                session.out().println(NMsg.ofC("generated %s (%s operations)", name,
                        imported.scan().operationCount()));
            } catch (RuntimeException ex) {
                result.failures.add(moduleDir + ": " + ex.getMessage());
                session.err().println(NMsg.ofC("failed %s: %s", moduleDir, ex.getMessage()));
            }
        }
        return result;
    }

    private static boolean hasWsRest(NPath moduleDir) {
        if (moduleDir.resolve("ws-rest").exists()) {
            return true;
        }
        for (NPath p : moduleDir.walk(3).filter(x -> x.isDirectory() && x.name().equals("ws-rest")).toList()) {
            return true;
        }
        return false;
    }

    private static boolean matches(Options o, NPath dir, ModuleInfo info) {
        if (o.getModules().isEmpty()) {
            return true;
        }
        for (String m : o.getModules()) {
            if (ScanFilters.glob(m, dir.name())
                    || ScanFilters.glob(m, info.id)
                    || ScanFilters.glob(m, info.name)
                    || (info.id != null && info.id.contains(m))) {
                return true;
            }
        }
        return false;
    }

    private static ModuleInfo readModule(NPath descriptor) {
        ModuleInfo m = new ModuleInfo();
        try {
            NObjectElement o = NoApiFormats.read(descriptor, NoApiFormat.JSON).asObject().get();
            String id = o.getStringValue("id").orNull();
            m.name = o.getStringValue("name").orNull();
            if (id != null) {
                int hash = id.indexOf('#');
                String base = hash > 0 ? id.substring(0, hash) : id;
                int colon = base.indexOf(':');
                m.id = colon >= 0 ? base.substring(colon + 1) : base;
                if (hash > 0) {
                    m.version = id.substring(hash + 1);
                }
            }
            if (m.id == null) {
                m.id = descriptor.parent().name();
            }
        } catch (RuntimeException ex) {
            m.id = descriptor.parent().name();
        }
        return m;
    }

    private static class ModuleInfo {
        String id;
        String name;
        String version;
    }
}
