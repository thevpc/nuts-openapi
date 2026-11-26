package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.elem.NArrayElementBuilder;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NObjectElement;
import net.thevpc.nuts.elem.NObjectElementBuilder;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Real protos regression fixtures. Disabled by default; run with:
 *
 * <pre>
 * mvn -Pprotos-it -pl noapi test
 * mvn -Pprotos-it -Dnoapi.update.protos.manifests=true -pl noapi test
 * </pre>
 */
public class ProtosIntegrationTest {

    private static final String[] MODULES = {
            "protos-modules/protos-modules-edu/edu-course-work",
            "protos-modules/protos-modules-fiscal-declarations",
            "protos-modules/protos-modules-edu/edu-timetabling"
    };

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    @Test
    public void protosManifests() throws Exception {
        Assume.assumeTrue("enable with -Pprotos-it", Boolean.getBoolean("protos.it"));
        String root = System.getProperty("protos.root", "/home/vpc/wprojects/cts/protos");
        Path rootPath = Paths.get(root);
        Assume.assumeTrue("protos root not found: " + rootPath, Files.isDirectory(rootPath));

        boolean update = Boolean.getBoolean("noapi.update.protos.manifests");
        Path resources = resourcesDir();
        Files.createDirectories(resources);

        for (String module : MODULES) {
            Path moduleDir = rootPath.resolve(module);
            assertTrue("missing protos module: " + moduleDir, Files.isDirectory(moduleDir));

            Path out = Files.createTempDirectory("noapi-protos-manifest-").resolve("api.json");
            NoapiImportCommand.Result r = NoapiImportCommand.run(
                    new NoapiImportCommand.Options()
                            .setInput(moduleDir.toString())
                            .setOutput(out.toString())
                            .setForce(true)
                            .setStrict(false));
            assertFalse("scan errors for " + module + ": " + diagnostics(r),
                    r.scan().diagnostics().hasErrors());
            assertTrue("no operations for " + module, r.scan().operationCount() > 0);

            NElement doc = NoApiFormats.read(NPath.of(out.toString()), NoApiFormat.JSON);
            String manifest = manifest(module, doc);

            String fileName = module.replace('/', '_').replace('\\', '_') + ".manifest.json";
            Path expected = resources.resolve(fileName);
            if (update) {
                Files.write(expected, manifest.getBytes(StandardCharsets.UTF_8));
                System.out.println("updated " + expected);
            } else {
                assertTrue("missing manifest " + expected
                                + " (run with -Dnoapi.update.protos.manifests=true)",
                        Files.isRegularFile(expected));
                String expectedText = new String(Files.readAllBytes(expected), StandardCharsets.UTF_8);
                assertEquals("manifest mismatch for " + module
                        + " (run with -Dnoapi.update.protos.manifests=true to refresh)", expectedText, manifest);
            }
        }
    }

    @Test
    public void protosBatchPdfs() throws Exception {
        Assume.assumeTrue("enable with -Pprotos-it -Dprotos.pdf=true",
                Boolean.getBoolean("protos.it") && Boolean.getBoolean("protos.pdf"));
        String root = System.getProperty("protos.root", "/home/vpc/wprojects/cts/protos");
        Path modules = Paths.get(root).resolve("protos-modules");
        Assume.assumeTrue("protos modules not found: " + modules, Files.isDirectory(modules));
        Path out = Files.createTempDirectory("noapi-protos-pdf-");
        NoapiBatchCommand.Result r = NoapiBatchCommand.run(
                net.thevpc.nuts.core.NSession.of(),
                new NoapiBatchCommand.Options()
                        .setRoot(modules.toString())
                        .setOutputDir(out.toString())
                        .addModule("edu-course-work")
                        .addModule("protos-modules-fiscal-declarations")
                        .addModule("edu-timetabling")
                        .setLimit(3)
                        .setKeep(true));
        assertEquals("batch failures: " + r.failures, 0, r.failures.size());
        assertEquals(3, r.generated);
        long pdfs = Files.walk(out).filter(p -> p.getFileName().toString().endsWith(".pdf")).count();
        assertEquals(3, pdfs);
    }

    private static Path resourcesDir() {
        Path a = Paths.get("src/test/resources/protos");
        if (Files.isDirectory(a.getParent())) {
            return a;
        }
        Path b = Paths.get("noapi/src/test/resources/protos");
        if (Files.isDirectory(b.getParent())) {
            return b;
        }
        return a;
    }

    private static String manifest(String module, NElement doc) {
        NObjectElement root = doc.asObject().get();
        NObjectElement paths = root.getObject("paths").orElse(NObjectElement.ofEmpty());
        TreeSet<String> operations = new TreeSet<>();
        for (NElement pe : paths) {
            if (!pe.asPair().isPresent()) {
                continue;
            }
            String path = pe.asPair().get().key().asStringValue().orElse("");
            NObjectElement item = pe.asPair().get().value().asObject().orElse(NObjectElement.ofEmpty());
            for (NElement oe : item) {
                if (!oe.asPair().isPresent()) {
                    continue;
                }
                String method = oe.asPair().get().key().asStringValue().orElse("");
                if (!isHttpMethod(method)) {
                    continue;
                }
                NObjectElement op = oe.asPair().get().value().asObject().orElse(NObjectElement.ofEmpty());
                String id = op.getStringValue("operationId").orElse("");
                operations.add(method + " " + path + " " + id);
            }
        }
        NObjectElement schemas = root.getObjectByPath("components", "schemas").orElse(NObjectElement.ofEmpty());
        TreeSet<String> schemaNames = new TreeSet<>();
        for (NElement se : schemas) {
            if (se.asPair().isPresent()) {
                schemaNames.add(se.asPair().get().key().asStringValue().orElse(""));
            }
        }
        NObjectElementBuilder b = NObjectElementBuilder.of()
                .add("module", module)
                .add("operationCount", operations.size())
                .add("schemaCount", schemaNames.size());
        NArrayElementBuilder ops = NArrayElementBuilder.of();
        for (String op : operations) {
            ops.add(op);
        }
        b.add("operations", ops.build());
        NArrayElementBuilder ss = NArrayElementBuilder.of();
        for (String s : schemaNames) {
            ss.add(s);
        }
        b.add("schemas", ss.build());
        return NoApiFormats.write(b.build(), NoApiFormat.JSON, false);
    }

    private static boolean isHttpMethod(String m) {
        return "get".equals(m) || "post".equals(m) || "put".equals(m)
                || "delete".equals(m) || "patch".equals(m) || "head".equals(m)
                || "options".equals(m) || "trace".equals(m);
    }

    private static String diagnostics(NoapiImportCommand.Result r) {
        StringBuilder sb = new StringBuilder();
        for (ScanDiagnostics.Entry e : r.scan().diagnostics().entries()) {
            if (e.getLevel() == ScanDiagnostics.Level.ERROR) {
                sb.append(e).append('\n');
            }
        }
        return sb.toString();
    }
}
