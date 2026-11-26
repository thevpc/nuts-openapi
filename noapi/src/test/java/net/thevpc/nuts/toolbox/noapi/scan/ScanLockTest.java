package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ScanLockTest {

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    @Test
    public void lockAndCheckDetectDrift() throws Exception {
        Path dir = Files.createTempDirectory("noapi-lock-");
        Path src = dir.resolve("src/main/java/demo");
        Files.createDirectories(src);
        Path controller = src.resolve("LockController.java");
        Files.write(controller, source("/one").getBytes(StandardCharsets.UTF_8));

        Path api = dir.resolve("api.json");
        Files.write(api, ("{\"openapi\":\"3.0.0\",\"info\":{\"title\":\"Lock\",\"version\":\"1.0.0\"},"
                + "\"apis\":{\"scan\":{\"sources\":[\"" + dir.resolve("src").toString().replace("\\", "/") + "\"]}}}")
                .getBytes(StandardCharsets.UTF_8));
        Path lock = dir.resolve("scan.lock.json");

        NOpenAPIService service = new NOpenAPIService(NSession.of());
        service.run(api.toString(), ".adoc", null, new HashMap<>(), true, null, false,
                lock.toString(), true, false);
        assertTrue(Files.isRegularFile(lock));
        assertTrue(new String(Files.readAllBytes(lock), StandardCharsets.UTF_8).contains("/x/one"));

        // unchanged source: check must pass
        service.run(api.toString(), ".adoc", null, new HashMap<>(), true, null, false,
                lock.toString(), false, true);

        // source drift: check must fail
        Files.write(controller, source("/one", "/two").getBytes(StandardCharsets.UTF_8));
        try {
            service.run(api.toString(), ".adoc", null, new HashMap<>(), true, null, false,
                    lock.toString(), false, true);
            fail("expected lock drift");
        } catch (IllegalStateException ex) {
            assertTrue(ex.getMessage(), ex.getMessage().contains("drift"));
        }

        // refresh the lock, then check passes and contains the new operation
        service.run(api.toString(), ".adoc", null, new HashMap<>(), true, null, false,
                lock.toString(), true, false);
        assertTrue(new String(Files.readAllBytes(lock), StandardCharsets.UTF_8).contains("/x/two"));
        service.run(api.toString(), ".adoc", null, new HashMap<>(), true, null, false,
                lock.toString(), false, true);
    }

    private String source(String... paths) {
        StringBuilder sb = new StringBuilder("package demo;\n"
                + "import org.springframework.web.bind.annotation.*;\n"
                + "@RestController @RequestMapping(\"/x\")\n"
                + "public class LockController {\n");
        for (int i = 0; i < paths.length; i++) {
            sb.append("@GetMapping(\"").append(paths[i]).append("\") public String m")
                    .append(i).append("() { return \"x\"; }\n");
        }
        sb.append("}\n");
        return sb.toString();
    }
}
