package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.io.NPath;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class ScanEngineTest {

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    @Test
    public void scansPlainSpringWithSwaggerAnnotations() throws Exception {
        Path dir = Files.createTempDirectory("noapi-scan-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("DemoController.java"), controllerSource().getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("User.java"), userSource().getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(NPath.of(dir).toString());
        cfg.title = "Demo API";
        cfg.version = "1.0.0";

        ScanDiagnostics diag = new ScanDiagnostics();
        ScanEngine.ScanResult r = new ScanEngine(cfg, diag).scan();
        assertNotNull(r.document());
        assertEquals(2, r.operationCount());
        assertTrue(r.schemas().contains("User"));

        NElement doc = r.document();
        assertTrue(doc.toString().contains("/api/users/{id}"));
        assertTrue(doc.toString().contains("Returns the user with the given identifier."));
        assertTrue(doc.toString().contains("User display name"));
    }

    @Test
    public void scansProtosEduCourseWorkWhenAvailable() throws Exception {
        Assume.assumeTrue(Boolean.getBoolean("protos.it"));
        String root = "/home/vpc/wprojects/cts/protos/protos-modules/protos-modules-edu/edu-course-work";
        Assume.assumeTrue(Files.isDirectory(java.nio.file.Paths.get(root)));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(root);

        ScanDiagnostics diag = new ScanDiagnostics();
        ScanEngine.ScanResult r = new ScanEngine(cfg, diag).scan();
        assertNotNull(r.document());
        assertTrue("expected many operations, got " + r.operationCount(), r.operationCount() > 20);
        assertTrue("expected EduCourseWork schema", r.schemas().contains("EduCourseWork"));
        assertTrue("expected at least one param/response content", r.document().toString().contains("/edu-course-work"));
        System.out.println("protos edu-course-work operations=" + r.operationCount()
                + " schemas=" + r.schemas().size());
        for (ScanDiagnostics.Entry e : diag.entries()) {
            if (e.getLevel() == ScanDiagnostics.Level.ERROR) {
                System.out.println(e);
            }
        }

        NoapiImportCommand.Result imported = NoapiImportCommand.run(
                new NoapiImportCommand.Options()
                        .setInput(root)
                        .setOutput("/tmp/opencode/edu-course-work.api.json")
                        .setForce(true)
                        .setDryRun(false));
        System.out.println("written " + imported.output());
        assertNotNull(imported.text());

        net.thevpc.nuts.core.NSession session = net.thevpc.nuts.core.NSession.of();
        new net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService(session)
                .run(imported.output().toString(), null, null, new java.util.HashMap<>(), true, null, false);
        java.nio.file.Path dist = java.nio.file.Paths.get("/tmp/opencode/dist-version-2.0.0.0");
        assertTrue("expected PDF in " + dist, Files.isDirectory(dist));
        boolean pdf = Files.list(dist).anyMatch(p -> p.getFileName().toString().endsWith(".pdf"));
        assertTrue("expected PDF file in " + dist, pdf);
        System.out.println("pdf generated in " + dist + ": " + Files.list(dist).map(p -> p.getFileName().toString()).reduce("", (a, b) -> a + " " + b));
    }

    @Test
    public void readsQueryHeaderAndCookieParameters() throws Exception {
        Path dir = Files.createTempDirectory("noapi-params-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("ParamsController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/p\")\n")
                .concat("public class ParamsController {\n")
                .concat("  @GetMapping(\"/q\") public String q(\n")
                .concat("      @RequestParam(value=\"search\", required=false, defaultValue=\"all\") String s,\n")
                .concat("      @RequestHeader(\"X-Token\") String token,\n")
                .concat("      @CookieValue(\"sid\") String sid) { return s; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("search"));
        assertTrue(doc.contains("query"));
        assertTrue(doc.contains("X-Token"));
        assertTrue(doc.contains("header"));
        assertTrue(doc.contains("sid"));
        assertTrue(doc.contains("cookie"));
        assertTrue(doc.contains("all"));
    }

    @Test
    public void batchGeneratesOneProtosModuleWhenAvailable() throws Exception {
        Assume.assumeTrue(Boolean.getBoolean("protos.it"));
        String root = "/home/vpc/wprojects/cts/protos/protos-modules/protos-modules-edu";
        Assume.assumeTrue(Files.isDirectory(java.nio.file.Paths.get(root)));
        Path out = Files.createTempDirectory("noapi-batch-");
        NoapiBatchCommand.Result r = NoapiBatchCommand.run(
                net.thevpc.nuts.core.NSession.of(),
                new NoapiBatchCommand.Options()
                        .setRoot(root)
                        .setOutputDir(out.toString())
                        .addModule("edu-course-work")
                        .setLimit(1)
                        .setKeep(true));
        assertEquals("generated=" + r.generated + " failures=" + r.failures, 1, r.generated);
        assertTrue(r.failures.isEmpty());
        assertTrue(Files.walk(out).anyMatch(p -> p.getFileName().toString().endsWith(".pdf")));
    }

    @Test
    public void scansSourcesJarAndSidecar() throws Exception {
        Path dir = Files.createTempDirectory("noapi-jar-");
        Path jar = dir.resolve("demo-sources.jar");
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            addJarEntry(out, "demo/JarController.java",
                    "package demo;\n"
                            + "import org.springframework.web.bind.annotation.*;\n"
                            + "@RestController @RequestMapping(\"/jar\")\n"
                            + "public class JarController {\n"
                            + "  @PostMapping(\"/x\") public Thing x(@RequestBody Thing t) { return t; }\n"
                            + "}\n");
            addJarEntry(out, "demo/Thing.java",
                    "package demo; public class Thing { private String name; }\n");
            addJarEntry(out, "META-INF/noapi/JarController.api.json",
                    "{\"format\":\"noapi-kodor/1\",\"controller\":{\"class\":\"JarController\"},"
                            + "\"operations\":[{\"javaMethod\":\"x\",\"summary\":\"From jar sidecar\"}]}\n");
        }
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(jar.toString());
        ScanDiagnostics diag = new ScanDiagnostics();
        ScanEngine.ScanResult r = new ScanEngine(cfg, diag).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("/jar/x"));
        assertTrue(doc.contains("From jar sidecar"));
        assertTrue(doc.contains("#/components/schemas/Thing"));
    }

    @Test
    public void sidecarsInSchemaSourcesDoNotEmitOperations() throws Exception {
        Path dir = Files.createTempDirectory("noapi-sidecar-scope-");
        Path app = dir.resolve("app/src/main/java/demo");
        Files.createDirectories(app);
        Files.write(app.resolve("MainWS.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/main\")\n")
                .concat("public class MainWS {\n")
                .concat("  @GetMapping(\"/x\") public String x() { return \"x\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Path jar = dir.resolve("types.jar");
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            addJarEntry(out, "META-INF/noapi/OtherWS.api.json",
                    "{\"format\":\"noapi-kodor/1\",\"controller\":{\"class\":\"OtherWS\"},"
                            + "\"operations\":[{\"javaMethod\":\"other\",\"httpMethod\":\"GET\","
                            + "\"path\":\"/other/x\",\"summary\":\"Must not leak\"}]}\n");
        }
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.resolve("app").toString());
        cfg.addSchemaSource(jar.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("/main/x"));
        assertFalse("sidecars from schema sources must not add operations: " + doc,
                doc.contains("/other/x"));
    }

    @Test
    public void emitsOperationsFromSidecarOnlyJar() throws Exception {
        Path dir = Files.createTempDirectory("noapi-jaronly-");
        Path jar = dir.resolve("binary.jar");
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            addJarEntry(out, "META-INF/noapi/JarOnlyWS.api.json",
                    "{\"format\":\"noapi-kodor/1\",\"controller\":{\"class\":\"JarOnlyWS\",\"group\":\"Jar Only\",\"security\":\"authorized\"},"
                            + "\"operations\":[{\"operationId\":\"JarOnlyWS.ping\",\"javaMethod\":\"ping\",\"httpMethod\":\"GET\","
                            + "\"path\":\"/jar-only/ping\",\"summary\":\"Pings from a jar\",\"status\":200,"
                            + "\"response\":\"java.lang.String\"}]}\n");
        }
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(jar.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("/jar-only/ping"));
        assertTrue(doc.contains("Pings from a jar"));
        assertTrue(doc.contains("Jar Only"));
        assertTrue(doc.contains("bearerAuth"));
    }

    private void addJarEntry(java.util.jar.JarOutputStream out, String name, String text) throws Exception {
        java.util.jar.JarEntry e = new java.util.jar.JarEntry(name);
        out.putNextEntry(e);
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }

    @Test
    public void filtersByClassMethodAndPathGroup() throws Exception {
        Path dir = Files.createTempDirectory("noapi-filter-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("AController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/a\")\n")
                .concat("public class AController {\n")
                .concat("  @GetMapping(\"/keep\") public String keep() { return \"k\"; }\n")
                .concat("  @GetMapping(\"/secret\") public String secret() { return \"s\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("BController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/b\")\n")
                .concat("public class BController {\n")
                .concat("  @GetMapping(\"/other\") public String other() { return \"o\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        cfg.addInclude("class:AController");
        cfg.addExclude("method:secret");
        cfg.addGroup("Main", "path:/a/keep");
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("/a/keep"));
        assertFalse(doc.contains("/a/secret"));
        assertFalse(doc.contains("/b/other"));
        assertTrue(doc.contains("Main"));
    }

    @Test
    public void autoImportFromDocumentCustomApis() throws Exception {
        Path dir = Files.createTempDirectory("noapi-auto-");
        Path pkg = dir.resolve("src/main/java/demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("AutoController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/auto\")\n")
                .concat("public class AutoController {\n")
                .concat("  @GetMapping(\"/ping\") public String ping() { return \"pong\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Path api = dir.resolve("auto.api.json");
        String json = "{\n"
                + "  \"openapi\": \"3.0.0\",\n"
                + "  \"info\": {\"title\": \"Auto Imported API\", \"version\": \"1.0.0\"},\n"
                + "  \"custom\": {\"apis\": {\"scan\": {\"sources\": [\"" + dir.toString().replace("\\", "/") + "\"]}}}\n"
                + "}\n";
        Files.write(api, json.getBytes(StandardCharsets.UTF_8));

        new net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService(net.thevpc.nuts.core.NSession.of())
                .run(api.toString(), null, null, new java.util.HashMap<>(), false, null, false);
        Path dist = dir.resolve("dist-version-1.0.0");
        assertTrue("expected dist folder " + dist, Files.isDirectory(dist));
        assertTrue("expected pdf in " + dist, Files.list(dist).anyMatch(p -> p.getFileName().toString().endsWith(".pdf")));
    }

    @Test
    public void readsSwaggerTwoAndOpenApiThreeAnnotations() throws Exception {
        Path dir = Files.createTempDirectory("noapi-swagger-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("SwaggerController.java"), swaggerControllerSource().getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("Thing.java"), swaggerThingSource().getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("Find a thing"));
        assertTrue(doc.contains("Long notes about finding things"));
        assertTrue(doc.contains("A thing from Swagger 2"));
        assertTrue(doc.contains("Thing name"));
        assertTrue(doc.contains("abc"));
        assertTrue(doc.contains("A thing from OpenAPI 3"));
        assertTrue(doc.contains("openApiName"));
        assertTrue(doc.contains("xyz"));
    }

    private String swaggerControllerSource() {
        return "package demo;\n"
                + "import org.springframework.web.bind.annotation.*;\n"
                + "import io.swagger.annotations.*;\n"
                + "import io.swagger.v3.oas.annotations.Operation;\n"
                + "@RestController @RequestMapping(\"/sw2\") @Api(value = \"Swagger Two\")\n"
                + "public class SwaggerController {\n"
                + "  @ApiOperation(value = \"Find a thing\", notes = \"Long notes about finding things\")\n"
                + "  @GetMapping(\"/things/{id}\")\n"
                + "  public Thing get(@ApiParam(value = \"Thing id\") @PathVariable(\"id\") String id) { return null; }\n"
                + "  @Operation(summary = \"OpenAPI find\")\n"
                + "  @PostMapping(\"/things\")\n"
                + "  public Thing add(@RequestBody Thing thing) { return thing; }\n"
                + "}\n";
    }

    private String swaggerThingSource() {
        return "package demo;\n"
                + "import io.swagger.annotations.ApiModel;\n"
                + "import io.swagger.annotations.ApiModelProperty;\n"
                + "import io.swagger.v3.oas.annotations.media.Schema;\n"
                + "@ApiModel(description = \"A thing from Swagger 2\")\n"
                + "public class Thing {\n"
                + "  @ApiModelProperty(value = \"Thing name\", required = true, example = \"abc\")\n"
                + "  private String name;\n"
                + "  @Schema(description = \"A thing from OpenAPI 3\", required = true, example = \"xyz\")\n"
                + "  private String openApiName;\n"
                + "}\n";
    }

    @Test
    public void readsMethodLevelOpenApiParametersAndRequestBody() throws Exception {
        Path dir = Files.createTempDirectory("noapi-openapi-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("OpenApiController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("import io.swagger.v3.oas.annotations.*;\n")
                .concat("import io.swagger.v3.oas.annotations.media.*;\n")
                .concat("import io.swagger.v3.oas.annotations.parameters.RequestBody;\n")
                .concat("@RestController @RequestMapping(\"/oa\")\n")
                .concat("public class OpenApiController {\n")
                .concat("  @Operation(summary = \"Search things\")\n")
                .concat("  @Parameters({@Parameter(name=\"q\", in=\"query\", description=\"Query text\")})\n")
                .concat("  @RequestBody(description=\"Thing body\", required=true, content=@Content(schema=@Schema(implementation=Thing.class)))\n")
                .concat("  @PostMapping(\"/search\") public Thing search() { return null; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("Thing.java"), "package demo; public class Thing { private String name; }\n".getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("Query text"));
        assertTrue(doc.contains("Thing body"));
        assertTrue(doc.contains("#/components/schemas/Thing"));
    }

    @Test
    public void readsScanConfigFileWithTextAndOverrides() throws Exception {
        Path dir = Files.createTempDirectory("noapi-config-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("CfgController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/cfg\")\n")
                .concat("public class CfgController {\n")
                .concat("  @PostMapping(\"/x\") public String addX() { return \"x\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Path cfg = dir.resolve("scan.json");
        String json = "{\n"
                + "  \"sources\": [\"" + dir.toString().replace("\\", "/") + "\"],\n"
                + "  \"text\": {\"what\": \"Widget\"},\n"
                + "  \"overrides\": {\"CfgController.addX\": {\"summary\": \"Makes a ${what}.\"}}\n"
                + "}\n";
        Files.write(cfg, json.getBytes(StandardCharsets.UTF_8));
        NoapiImportCommand.Result r = NoapiImportCommand.run(new NoapiImportCommand.Options()
                .setConfig(cfg.toString())
                .setOutput(dir.resolve("out.json").toString())
                .setForce(true));
        assertTrue(r.text().contains("Makes a Widget."));
    }

    @Test
    public void appliesSharedTextAndOperationOverrides() throws Exception {
        Path dir = Files.createTempDirectory("noapi-override-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("OverrideController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/ov\")\n")
                .concat("public class OverrideController {\n")
                .concat("  @PostMapping(\"/foo\") public String addFoo() { return \"f\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        cfg.text.put("entity", "Thing");
        ScanConfig.OperationOverride ov = new ScanConfig.OperationOverride();
        ov.summary = "Creates a ${entity}.";
        ov.description = "Config description.";
        ov.group = "Overridden";
        cfg.overrides.put("OverrideController.addFoo", ov);
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("Creates a Thing."));
        assertTrue(doc.contains("Config description."));
        assertTrue(doc.contains("Overridden"));
    }

    @Test
    public void readsNoapiAnnotations() throws Exception {
        Path dir = Files.createTempDirectory("noapi-ann-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("AnnController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("import net.thevpc.noapi.annotations.*;\n")
                .concat("@NoApiGroup(\"Custom Group\")\n")
                .concat("@RestController @RequestMapping(\"/ann\")\n")
                .concat("public class AnnController {\n")
                .concat("  @NoApiDoc(summary=\"Custom summary\", description=\"Custom description\")\n")
                .concat("  @GetMapping(\"/x\") public AnnThing x() { return null; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("AnnThing.java"), "package demo;\n"
                .concat("import net.thevpc.noapi.annotations.*;\n")
                .concat("@NoApiDoc(description=\"Custom schema description\")\n")
                .concat("public class AnnThing {\n")
                .concat("  @NoApiExample(\"abc\") @NoApiName(\"renamed\")\n")
                .concat("  private String name;\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("Custom summary"));
        assertTrue(doc.contains("Custom description"));
        assertTrue(doc.contains("Custom Group"));
        assertTrue(doc.contains("Custom schema description"));
        assertTrue(doc.contains("renamed"));
        assertTrue(doc.contains("abc"));
    }

    @Test
    public void readsGlobalSecuritySchemeAndRequirement() throws Exception {
        Path dir = Files.createTempDirectory("noapi-sec-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("SecController.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("import io.swagger.v3.oas.annotations.security.*;\n")
                .concat("@SecurityScheme(name=\"jwt\", type=SecuritySchemeType.HTTP, scheme=\"bearer\", bearerFormat=\"JWT\")\n")
                .concat("@RestController @RequestMapping(\"/sec\")\n")
                .concat("public class SecController {\n")
                .concat("  @SecurityRequirement(name=\"jwt\")\n")
                .concat("  @GetMapping(\"/x\") public String x() { return \"x\"; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("securitySchemes"));
        assertTrue(doc.contains("jwt"));
        assertTrue(doc.contains("bearerFormat"));
    }

    @Test
    public void promotesNoapiDocsFromServiceApiAndImpl() throws Exception {
        Path dir = Files.createTempDirectory("noapi-service-");
        Path pkg = dir.resolve("demo");
        Files.createDirectories(pkg);
        Files.write(pkg.resolve("DemoModule.java"), "package demo;\n"
                .concat("import net.thevpc.noapi.annotations.*;\n")
                .concat("@NoApiGroup(\"Service Group\")\n")
                .concat("public interface DemoModule {\n")
                .concat("  @NoApiDoc(summary=\"From service\", description=\"Service description\")\n")
                .concat("  Thing addThing(@NoApiParam(description=\"The demo value\", example=\"abc\") Thing value);\n")
                .concat("  @NoApiIgnore\n")
                .concat("  void removeThing(String id);\n")
                .concat("  Thing updateThing(Thing value);\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("DemoModuleImpl.java"), "package demo;\n"
                .concat("public class DemoModuleImpl implements DemoModule {\n")
                .concat("  /** Implementation docs. */\n")
                .concat("  public Thing addThing(Thing value) { return value; }\n")
                .concat("  public void removeThing(String id) { }\n")
                .concat("  /** Updates a thing from the implementation. */\n")
                .concat("  public Thing updateThing(Thing value) { return value; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("DemoWS.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/demo\")\n")
                .concat("@AppModuleWS(DemoModule.class)\n")
                .concat("public class DemoWS {\n")
                .concat("  private DemoModule demo;\n")
                .concat("  @PostMapping(\"/thing\") public Thing addThing(@RequestBody Thing value) { return null; }\n")
                .concat("  @PutMapping(\"/thing\") public Thing updateThing(@RequestBody Thing value) { return null; }\n")
                .concat("  @DeleteMapping(\"/thing/{id}\") public String removeThing(@PathVariable(\"id\") String id) { return null; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(pkg.resolve("Thing.java"), "package demo; public class Thing { private String name; }\n".getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanEngine.ScanResult r = new ScanEngine(cfg, new ScanDiagnostics()).scan();
        String doc = r.document().toString();
        assertTrue(doc.contains("From service"));
        assertTrue(doc.contains("Service description"));
        assertTrue(doc.contains("The demo value"));
        assertTrue("the service parameter example is promoted: " + doc, doc.contains("abc"));
        assertTrue(doc.contains("Service Group"));
        assertTrue("service-impl Javadoc is promoted: " + doc, doc.contains("Updates a thing from the implementation."));
        assertFalse("the service method marked @NoApiIgnore must not be exposed: " + doc,
                doc.contains("/demo/thing/{id}"));
    }

    @Test
    public void promotesNoapiDocsFromBinaryServiceJar() throws Exception {
        Path dir = Files.createTempDirectory("noapi-binservice-");
        Path binSrc = dir.resolve("bin-src");
        Path ann = binSrc.resolve("net/thevpc/noapi/annotations");
        Files.createDirectories(ann);
        writeAnnotationStub(ann, "NoApiDoc",
                "String summary() default \"\"; String description() default \"\"; boolean hidden() default false;");
        writeAnnotationStub(ann, "NoApiParam",
                "String description() default \"\"; String example() default \"\"; boolean required() default true;");
        writeAnnotationStub(ann, "NoApiGroup", "String value();");
        writeAnnotationStub(ann, "NoApiIgnore", "");

        Path binDemo = binSrc.resolve("demo");
        Files.createDirectories(binDemo);
        Files.write(binDemo.resolve("BinModule.java"), "package demo;\n"
                .concat("import net.thevpc.noapi.annotations.*;\n")
                .concat("@NoApiGroup(\"Binary Group\")\n")
                .concat("public interface BinModule {\n")
                .concat("  @NoApiDoc(summary=\"Binary summary\", description=\"Binary description\")\n")
                .concat("  String doIt(@NoApiParam(description=\"Binary param\", example=\"bin\") String value);\n")
                .concat("  @NoApiIgnore\n")
                .concat("  void hideMe(String id);\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(binDemo.resolve("BinModuleImpl.java"), "package demo;\n"
                .concat("public class BinModuleImpl implements BinModule {\n")
                .concat("  public String doIt(String value) { return value; }\n")
                .concat("  public void hideMe(String id) { }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));
        Path classes = dir.resolve("bin-classes");
        Files.createDirectories(classes);
        compileJava(binSrc, classes);
        Path jar = dir.resolve("bin-service.jar");
        jarDirectory(classes, jar);

        Path appSrc = dir.resolve("app-src/demo");
        Files.createDirectories(appSrc);
        Files.write(appSrc.resolve("BinWS.java"), "package demo;\n"
                .concat("import org.springframework.web.bind.annotation.*;\n")
                .concat("@RestController @RequestMapping(\"/bin\")\n")
                .concat("@AppModuleWS(BinModule.class)\n")
                .concat("public class BinWS {\n")
                .concat("  private BinModule bin;\n")
                .concat("  @PostMapping(\"/x\") public String doIt(@RequestBody String value) { return null; }\n")
                .concat("  @DeleteMapping(\"/hide/{id}\") public String hideMe(@PathVariable(\"id\") String id) { return null; }\n")
                .concat("}\n").getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.resolve("app-src").toString());
        cfg.addSchemaSource(jar.toString());
        ScanDiagnostics diag = new ScanDiagnostics();
        ScanEngine.ScanResult r = new ScanEngine(cfg, diag).scan();
        String doc = r.document().toString();
        assertTrue(doc, doc.contains("Binary summary"));
        assertTrue(doc, doc.contains("Binary description"));
        assertTrue(doc, doc.contains("Binary param"));
        assertTrue(doc, doc.contains("bin"));
        assertTrue(doc, doc.contains("Binary Group"));
        assertFalse("binary service @NoApiIgnore must hide the operation: " + doc,
                doc.contains("/bin/hide/{id}"));
    }

    private void writeAnnotationStub(Path dir, String name, String members) throws Exception {
        String body = "package net.thevpc.noapi.annotations;\n"
                + "import java.lang.annotation.*;\n"
                + "@Retention(RetentionPolicy.RUNTIME)\n"
                + "@Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD, ElementType.PARAMETER})\n"
                + "public @interface " + name + " { " + members + " }\n";
        Files.write(dir.resolve(name + ".java"), body.getBytes(StandardCharsets.UTF_8));
    }

    private void compileJava(Path srcDir, Path outDir) throws Exception {
        javax.tools.JavaCompiler compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
        List<java.io.File> files = new ArrayList<>();
        Files.walk(srcDir).filter(p -> p.toString().endsWith(".java"))
                .forEach(p -> files.add(p.toFile()));
        javax.tools.StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8);
        Iterable<? extends javax.tools.JavaFileObject> units = fm.getJavaFileObjectsFromFiles(files);
        boolean ok = compiler.getTask(null, fm, null,
                Arrays.asList("-d", outDir.toString()), null, units).call();
        fm.close();
        assertTrue("javac failed", ok);
    }

    private void jarDirectory(Path dir, Path jar) throws Exception {
        try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            Files.walk(dir).filter(Files::isRegularFile).forEach(p -> {
                try {
                    String name = dir.relativize(p).toString().replace('\\', '/');
                    java.util.jar.JarEntry e = new java.util.jar.JarEntry(name);
                    out.putNextEntry(e);
                    Files.copy(p, out);
                    out.closeEntry();
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            });
        }
    }

    @Test
    public void kodorSidecarEnrichesGeneratedController() throws Exception {
        Path dir = Files.createTempDirectory("noapi-kodor-");
        Path java = dir.resolve("src/main/java/demo");
        Path resources = dir.resolve("src/main/resources/META-INF/noapi");
        Files.createDirectories(java);
        Files.createDirectories(resources);
        Files.write(java.resolve("KodorController.java"), kodorControllerSource().getBytes(StandardCharsets.UTF_8));
        Files.write(java.resolve("Foo.java"), "package demo; public class Foo { private String name; }\n".getBytes(StandardCharsets.UTF_8));
        Files.write(resources.resolve("KodorController.api.json"), kodorSidecar().getBytes(StandardCharsets.UTF_8));

        ScanConfig cfg = new ScanConfig();
        cfg.addSource(dir.toString());
        ScanDiagnostics diag = new ScanDiagnostics();
        ScanEngine.ScanResult r = new ScanEngine(cfg, diag).scan();
        assertNotNull(r.document());
        String doc = r.document().toString();
        assertTrue(doc.contains("Creates a Foo from Kodor."));
        assertTrue(doc.contains("Kodor Group"));
        assertTrue(doc.contains("\"202\""));
        assertTrue(doc.contains("The foo to create"));
        assertTrue(doc.contains("bearerAuth"));
        assertTrue(doc.contains("sidecar"));
    }

    private String kodorControllerSource() {
        return "package demo;\n"
                + "import org.springframework.web.bind.annotation.*;\n"
                + "@RestController\n"
                + "@RequestMapping(\"/kodor\")\n"
                + "public class KodorController {\n"
                + "  @PostMapping(\"/foo\")\n"
                + "  public Foo addFoo(@RequestBody Foo foo) { return foo; }\n"
                + "}\n";
    }

    private String kodorSidecar() {
        return "{\n"
                + "  \"format\": \"noapi-kodor/1\",\n"
                + "  \"controller\": {\"class\": \"KodorController\", \"group\": \"Kodor Group\", \"security\": \"authorized\"},\n"
                + "  \"operations\": [{\n"
                + "    \"operationId\": \"KodorController.addFoo\",\n"
                + "    \"javaMethod\": \"addFoo\",\n"
                + "    \"httpMethod\": \"POST\",\n"
                + "    \"path\": \"/kodor/foo\",\n"
                + "    \"kind\": \"CREATED\",\n"
                + "    \"entity\": \"Foo\",\n"
                + "    \"status\": 202,\n"
                + "    \"summary\": \"Creates a Foo from Kodor.\",\n"
                + "    \"params\": [{\"name\": \"foo\", \"in\": \"body\", \"description\": \"The foo to create\"}]\n"
                + "  }]\n"
                + "}\n";
    }

    private String controllerSource() {
        return "package demo;\n"
                + "import org.springframework.web.bind.annotation.*;\n"
                + "import io.swagger.v3.oas.annotations.Operation;\n"
                + "import io.swagger.v3.oas.annotations.Parameter;\n"
                + "/** Demo endpoints. */\n"
                + "@RestController\n"
                + "@RequestMapping(\"/api\")\n"
                + "public class DemoController {\n"
                + "  /** Returns a user. */\n"
                + "  @Operation(summary = \"Returns the user with the given identifier.\")\n"
                + "  @GetMapping(\"/users/{id}\")\n"
                + "  public User get(@Parameter(description = \"User identifier\") @PathVariable(\"id\") String id) { return null; }\n"
                + "  /** Creates a user. */\n"
                + "  @PostMapping(\"/users\")\n"
                + "  public User add(@RequestBody User user) { return null; }\n"
                + "}\n";
    }

    private String userSource() {
        return "package demo;\n"
                + "/** A user account. */\n"
                + "public class User {\n"
                + "  /** User display name. */\n"
                + "  private String name;\n"
                + "  public String getName() { return name; }\n"
                + "  public void setName(String name) { this.name = name; }\n"
                + "}\n";
    }
}
