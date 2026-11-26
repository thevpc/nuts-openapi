package net.thevpc.nuts.toolbox.noapi.convert;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.toolbox.noapi.model.MStoreModel;
import net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService;
import net.thevpc.nuts.toolbox.noapi.store.swagger.SwaggerStore;
import org.junit.BeforeClass;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * OpenAPI {@code tags} are groups: they are read into the model and rendered as top-level PDF
 * sections instead of a flat path list.
 */
public class TagGroupingTest {

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    private static final String JSON = "{\n"
            + "  \"openapi\": \"3.0.0\",\n"
            + "  \"info\": {\"title\": \"Grouped API\", \"version\": \"1.0.0\"},\n"
            + "  \"custom\": {\"openapi-document-id\": \"grouped\"},\n"
            + "  \"tags\": [\n"
            + "    {\"name\": \"Billing\", \"description\": \"Billing endpoints\"},\n"
            + "    {\"name\": \"Admin\", \"description\": \"Admin endpoints\"}\n"
            + "  ],\n"
            + "  \"paths\": {\n"
            + "    \"/billing\": {\"get\": {\"tags\": [\"Billing\"], \"responses\": {\"200\": {\"description\": \"OK\"}}}},\n"
            + "    \"/admin\": {\"get\": {\"tags\": [\"Admin\"], \"responses\": {\"200\": {\"description\": \"OK\"}}}}\n"
            + "  }\n"
            + "}";

    @Test
    public void storeReadsTagsAndDescriptions() {
        NElement doc = NoApiFormats.readString(JSON, NoApiFormat.JSON);
        MStoreModel model = new SwaggerStore().loadStoreModel(doc);
        assertEquals(2, model.getPaths().size());
        assertEquals("Billing", model.getPaths().get(0).calls.get(0).tags.get(0));
        assertEquals("Admin", model.getPaths().get(1).calls.get(0).tags.get(0));
        assertEquals("Billing endpoints", model.getTagDescriptions().get("Billing"));
        assertEquals("Admin endpoints", model.getTagDescriptions().get("Admin"));
    }

    @Test
    public void adocRendersGroupSections() throws Exception {
        Path dir = Files.createTempDirectory("noapi-groups-");
        Path api = dir.resolve("grouped.api.json");
        Files.write(api, JSON.getBytes(StandardCharsets.UTF_8));
        new NOpenAPIService(NSession.of()).run(api.toString(), ".adoc", null,
                new HashMap<>(), true, null, false);
        Path adoc = dir.resolve("dist-version-1.0.0/grouped.api-1.0.0.adoc");
        assertTrue("expected " + adoc, Files.isRegularFile(adoc));
        String text = new String(Files.readAllBytes(adoc), StandardCharsets.UTF_8);
        assertTrue(text, text.contains("== Billing"));
        assertTrue(text, text.contains("== Admin"));
        assertTrue(text, text.contains("Billing endpoints"));
        assertTrue(text, text.contains("Admin endpoints"));
    }
}
