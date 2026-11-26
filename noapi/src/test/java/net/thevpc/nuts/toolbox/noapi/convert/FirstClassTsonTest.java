package net.thevpc.nuts.toolbox.noapi.convert;

import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.elem.NElement;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * TSON is NoAPI's first-class format: the NoAPI sections are written at the document root, while
 * JSON/YAML keep the standard OpenAPI {@code custom} extension object.
 */
public class FirstClassTsonTest {

    @BeforeClass
    public static void boot() {
        Nuts.require();
    }

    private static final String JSON = "{\n"
            + "  \"openapi\": \"3.0.0\",\n"
            + "  \"info\": {\"title\": \"t\", \"version\": \"1\"},\n"
            + "  \"custom\": {\n"
            + "    \"openapi-document-id\": \"my-api\",\n"
            + "    \"config\": {\"a\": 1},\n"
            + "    \"variables\": {\"v\": \"1\"},\n"
            + "    \"multi-document\": {\"internal\": {}},\n"
            + "    \"apis\": {\"scan\": {\"sources\": [\"src\"]}},\n"
            + "    \"x-vendor\": \"keep\"\n"
            + "  },\n"
            + "  \"paths\": {}\n"
            + "}";

    @Test
    public void jsonCustomSectionsAreWrittenFirstClass() {
        NElement model = NoApiConversion.readModelString(JSON, NoApiFormat.JSON, NoApiConversion.Kind.API);
        NoApiConversion.Result tson = NoApiConversion.toTson(model, NoApiConversion.Kind.API, true);
        assertTrue(tson.note(), tson.condensed());
        String text = tson.text();
        assertTrue(text, text.contains("id: my-api"));
        assertTrue(text, text.contains("config {"));
        assertTrue(text, text.contains("variables {"));
        assertTrue(text, text.contains("multi-document {"));
        assertTrue(text, text.contains("apis {"));
        assertTrue(text, text.contains("scan {"));
        assertTrue("arbitrary extensions stay in custom: " + text, text.contains("custom {"));
        assertTrue(text, text.contains("x-vendor"));
        assertFalse("the document id is not repeated in custom: " + text, text.contains("openapi-document-id"));
        assertFalse("NoAPI sections are not nested in custom: " + text, text.contains("custom {\n  config"));

        String json = NoApiFormats.write(model, NoApiFormat.JSON, false);
        assertTrue("JSON keeps the standard custom extension: " + json, json.contains("\"custom\""));
        assertTrue(json, json.contains("\"config\""));
    }

    @Test
    public void firstClassTsonRoundTrips() {
        NElement model = NoApiConversion.readModelString(JSON, NoApiFormat.JSON, NoApiConversion.Kind.API);
        String tson = NoApiConversion.toTson(model, NoApiConversion.Kind.API, true).text();
        NElement back = NoApiConversion.readModelString(tson, NoApiFormat.TSON, NoApiConversion.Kind.API);
        String diff = NoApiTreeComparator.diff(model, back, "$");
        org.junit.Assert.assertNull("round trip diff: " + diff, diff);
    }

    @Test
    public void firstClassTsonIsAcceptedDirectly() {
        String tson = "@openapi(\"3.0.0\")\n"
                + "info { title: \"t\" version: \"1\" }\n"
                + "config { a: 1 }\n"
                + "variables { v: \"1\" }\n"
                + "apis { scan { sources: [\"src\"] } }\n"
                + "custom { x-vendor: \"keep\" }\n"
                + "paths {}\n";
        NElement root = new CondensedTsonDesugarer(new NoApiDiagnostics("test")).desugar(
                NoApiFormats.readString(tson, NoApiFormat.TSON));
        assertNotNull(root.asObject().orNull());
        assertTrue(root.asObject().get().getByPath("custom", "config", "a").isPresent());
        assertTrue(root.asObject().get().getByPath("custom", "variables", "v").isPresent());
        assertTrue(root.asObject().get().getByPath("custom", "apis", "scan", "sources").isPresent());
        assertTrue(root.asObject().get().getByPath("custom", "x-vendor").isPresent());
    }
}
