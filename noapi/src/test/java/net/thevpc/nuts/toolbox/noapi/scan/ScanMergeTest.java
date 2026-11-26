package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ScanMergeTest {

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    @Test
    public void mergeKeepsManualEditsAndAddsNewOperations() throws Exception {
        Path dir = Files.createTempDirectory("noapi-merge-");
        Path src = dir.resolve("src/main/java/demo");
        Files.createDirectories(src);
        Path controller = src.resolve("MergeController.java");
        Files.write(controller, source("/one", "One op.").getBytes(StandardCharsets.UTF_8));

        Path output = dir.resolve("api.json");
        NoapiImportCommand.run(new NoapiImportCommand.Options()
                .setInput(dir.resolve("src").toString())
                .setOutput(output.toString())
                .setForce(true));

        // manual edits: change the summary and add an operation that the scanner does not know
        NElement doc = NoApiFormats.read(net.thevpc.nuts.io.NPath.of(output.toString()), NoApiFormat.JSON);
        NObjectElement root = doc.asObject().get();
        NObjectElement paths = root.getObject("paths").get();
        NObjectElementBuilder pathsB = ApiBuilder.obj();
        for (NElement p : paths) {
            NPairElement pair = p.asPair().get();
            if ("/x/one".equals(pair.key().asStringValue().orElse(""))) {
                NObjectElementBuilder op = ApiBuilder.obj();
                for (NElement m : pair.value().asObject().get()) {
                    NPairElement mp = m.asPair().get();
                    if ("get".equals(mp.key().asStringValue().orElse(""))) {
                        NObjectElementBuilder get = ApiBuilder.obj();
                        for (NElement gm : mp.value().asObject().get()) {
                            NPairElement gmp = gm.asPair().get();
                            if ("summary".equals(gmp.key().asStringValue().orElse(""))) {
                                get.add("summary", "Manual summary");
                            } else {
                                get.add(gmp.key(), gmp.value());
                            }
                        }
                        op.add("get", get.build());
                    } else {
                        op.add(mp.key(), mp.value());
                    }
                }
                pathsB.add(pair.key(), op.build());
            } else {
                pathsB.add(pair.key(), pair.value());
            }
        }
        pathsB.add("/manual", ApiBuilder.obj()
                .add("get", ApiBuilder.obj()
                        .add("summary", "Manual operation")
                        .add("responses", ApiBuilder.obj()
                                .add("200", ApiBuilder.obj().add("description", "OK").build())
                                .build())
                        .build())
                .build());
        NObjectElementBuilder rootB = ApiBuilder.obj();
        for (NElement m : root) {
            NPairElement p = m.asPair().get();
            if ("paths".equals(p.key().asStringValue().orElse(""))) {
                rootB.add("paths", pathsB.build());
            } else {
                rootB.add(p.key(), p.value());
            }
        }
        Files.write(output, NoApiFormats.write(rootB.build(), NoApiFormat.JSON, false)
                .getBytes(StandardCharsets.UTF_8));

        // a new endpoint appears in the source
        Files.write(controller, source("/one", "One op.", "/two", "Two op.").getBytes(StandardCharsets.UTF_8));
        NoapiImportCommand.run(new NoapiImportCommand.Options()
                .setInput(dir.resolve("src").toString())
                .setOutput(output.toString())
                .setMerge(true));

        String merged = new String(Files.readAllBytes(output), StandardCharsets.UTF_8);
        assertTrue(merged, merged.contains("Manual summary"));
        assertTrue(merged, merged.contains("Manual operation"));
        assertTrue(merged, merged.contains("/x/two"));
        assertTrue(merged, merged.contains("Two op."));
    }

    private String source(String... entries) {
        StringBuilder sb = new StringBuilder("package demo;\n"
                + "import org.springframework.web.bind.annotation.*;\n"
                + "@RestController @RequestMapping(\"/x\")\n"
                + "public class MergeController {\n");
        for (int i = 0; i < entries.length; i += 2) {
            String path = entries[i];
            String doc = entries[i + 1];
            sb.append("/** ").append(doc).append(" */\n");
            sb.append("@GetMapping(\"").append(path).append("\") public String m")
                    .append(i).append("() { return \"x\"; }\n");
        }
        sb.append("}\n");
        return sb.toString();
    }
}
