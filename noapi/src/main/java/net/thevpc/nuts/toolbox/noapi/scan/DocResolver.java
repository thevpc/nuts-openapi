package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithJavadoc;
import com.github.javaparser.javadoc.Javadoc;
import com.github.javaparser.javadoc.JavadocBlockTag;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves human documentation from, in order: Swagger/OpenAPI annotations, Javadoc, and naming
 * conventions. The resolver never throws when a source is missing; it always returns something
 * usable for the PDF.
 */
public class DocResolver {

    private static final Pattern HTML_TAG = Pattern.compile("<[^>]+>");
    private static final Pattern INLINE_TAG = Pattern.compile("\\{@(?:link|linkplain|code|literal|value)\\s+([^}]+)}");
    private static final Pattern FIRST_SENTENCE = Pattern.compile("^(.+?[.!?])(?:\\s|$)");
    private static final Pattern ENTITY_PATTERN = Pattern.compile(
            "^(?:add|create|insert|update|save|set|modify|remove|delete|clear|find|get|list|search|count|exists|check|activate|deactivate|enable|disable|publish|unpublish|submit|return|accept|reject|approve|cancel|close|open|lock|unlock|assign|copy|clone|validate|generate|reset|import|export|upload|download|process|compute|calculate|apply|withdraw|decide|archive|restore)([A-Z].*)$");

    public static class DocInfo {
        public String summary;
        public String description;
        public boolean summaryExplicit;
        public boolean descriptionExplicit;
        public final Map<String, String> params = new LinkedHashMap<>();
        public String returnDescription;
    }

    public DocInfo methodDoc(MethodDeclaration method) {
        DocInfo d = new DocInfo();
        AnnotationExpr op = AnnotationSupport.find(method, "Operation", "io.swagger.v3.oas.annotations.Operation");
        AnnotationExpr apiOp = AnnotationSupport.find(method, "ApiOperation", "io.swagger.annotations.ApiOperation");

        if (op != null) {
            d.summary = AnnotationSupport.string(op, "summary", null);
            d.description = AnnotationSupport.string(op, "description", null);
            d.summaryExplicit = !ApiBuilder.isBlank(d.summary);
            d.descriptionExplicit = !ApiBuilder.isBlank(d.description);
        }
        if (apiOp != null) {
            if (d.summary == null) {
                d.summary = AnnotationSupport.string(apiOp, "value", null);
                d.summaryExplicit = !ApiBuilder.isBlank(d.summary);
            }
            if (d.description == null) {
                d.description = AnnotationSupport.string(apiOp, "notes", null);
                d.descriptionExplicit = !ApiBuilder.isBlank(d.description);
            }
        }

        AnnotationExpr noapi = AnnotationSupport.find(method, "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
        if (noapi != null) {
            if (d.summary == null) {
                d.summary = AnnotationSupport.string(noapi, "summary", null);
                d.summaryExplicit = !ApiBuilder.isBlank(d.summary);
            }
            if (d.description == null) {
                d.description = AnnotationSupport.string(noapi, "description", null);
                d.descriptionExplicit = !ApiBuilder.isBlank(d.description);
            }
        }

        JavadocDoc jd = javadoc(method);
        if (d.summary == null && jd.summary != null) {
            d.summary = jd.summary;
            d.summaryExplicit = true;
        }
        if (d.description == null && jd.description != null) {
            d.description = jd.description;
            d.descriptionExplicit = true;
        }
        if (d.summary == null && d.description != null) {
            d.summary = firstSentence(d.description);
        }
        if (d.description == null) {
            d.description = d.summary;
        }
        d.params.putAll(jd.params);
        d.returnDescription = jd.returnDescription;

        // parameter annotations enrich the Javadoc text
        for (Parameter p : method.getParameters()) {
            String name = p.getNameAsString();
            AnnotationExpr pa = AnnotationSupport.find(p, "Parameter", "io.swagger.v3.oas.annotations.Parameter");
            AnnotationExpr apiPa = AnnotationSupport.find(p, "ApiParam", "io.swagger.annotations.ApiParam");
            String text = null;
            if (pa != null) {
                text = AnnotationSupport.string(pa, "description", null);
            }
            if (text == null && apiPa != null) {
                text = AnnotationSupport.string(apiPa, "value", null);
            }
            if (text == null) {
                AnnotationExpr noapiParam = AnnotationSupport.find(p, "NoApiParam",
                        "net.thevpc.noapi.annotations.NoApiParam");
                if (noapiParam != null) {
                    text = AnnotationSupport.string(noapiParam, "description", null);
                }
            }
            if (text != null) {
                d.params.put(name, text);
            }
        }
        return d;
    }

    public String typeDoc(NodeWithJavadoc<?> node) {
        AnnotationExpr schema = AnnotationSupport.find((com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?>) node,
                "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        AnnotationExpr apiModel = AnnotationSupport.find((com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?>) node,
                "ApiModel", "io.swagger.annotations.ApiModel");
        AnnotationExpr tag = AnnotationSupport.find((com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?>) node,
                "Tag", "io.swagger.v3.oas.annotations.tags.Tag");
        AnnotationExpr api = AnnotationSupport.find((com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?>) node,
                "Api", "io.swagger.annotations.Api");
        String s = null;
        if (schema != null) {
            s = AnnotationSupport.string(schema, "description", null);
        }
        if (s == null && apiModel != null) {
            s = AnnotationSupport.string(apiModel, "description", null);
        }
        if (s == null && tag != null) {
            s = AnnotationSupport.string(tag, "description", null);
        }
        if (s == null && api != null) {
            s = AnnotationSupport.string(api, "description", null);
        }
        if (s == null) {
            AnnotationExpr noapi = AnnotationSupport.find(
                    (com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?>) node,
                    "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
            if (noapi != null) {
                s = AnnotationSupport.string(noapi, "description", null);
            }
        }
        if (s == null) {
            s = javadoc(node).description;
        }
        return clean(s);
    }

    public String fieldDoc(com.github.javaparser.ast.body.FieldDeclaration field, com.github.javaparser.ast.body.VariableDeclarator variable) {
        AnnotationExpr schema = AnnotationSupport.find(field, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        AnnotationExpr apiProp = AnnotationSupport.find(field, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        String s = null;
        if (schema != null) {
            s = AnnotationSupport.string(schema, "description", null);
        }
        if (s == null && apiProp != null) {
            s = AnnotationSupport.string(apiProp, "value", null);
        }
        if (s == null) {
            AnnotationExpr noapi = AnnotationSupport.find(field, "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
            if (noapi != null) {
                s = AnnotationSupport.string(noapi, "description", null);
            }
        }
        if (s == null) {
            s = javadoc(field).description;
        }
        return clean(s);
    }

    public String parameterDoc(Parameter p, MethodDeclaration method) {
        AnnotationExpr pa = AnnotationSupport.find(p, "Parameter", "io.swagger.v3.oas.annotations.Parameter");
        AnnotationExpr apiPa = AnnotationSupport.find(p, "ApiParam", "io.swagger.annotations.ApiParam");
        String text = null;
        if (pa != null) {
            text = AnnotationSupport.string(pa, "description", null);
        }
        if (text == null && apiPa != null) {
            text = AnnotationSupport.string(apiPa, "value", null);
        }
        if (text == null) {
            AnnotationExpr noapi = AnnotationSupport.find(p, "NoApiParam", "net.thevpc.noapi.annotations.NoApiParam");
            if (noapi != null) {
                text = AnnotationSupport.string(noapi, "description", null);
            }
        }
        if (text == null) {
            JavadocDoc jd = javadoc(method);
            text = jd.params.get(p.getNameAsString());
        }
        if (text == null) {
            text = humanize(p.getNameAsString());
        }
        return clean(text);
    }

    public String humanize(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "";
        }
        String s = name.trim();
        StringBuilder sb = new StringBuilder();
        char prev = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (i > 0 && Character.isUpperCase(c)
                    && (Character.isLowerCase(prev) || (i + 1 < s.length() && Character.isLowerCase(s.charAt(i + 1))))
                    && prev != ' ' && prev != '_' && prev != '-') {
                sb.append(' ');
            }
            if (c == '_' || c == '-') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
            prev = c;
        }
        String out = sb.toString().trim().replaceAll("\\s+", " ");
        if (out.isEmpty()) {
            return out;
        }
        return Character.toUpperCase(out.charAt(0)) + (out.length() > 1 ? out.substring(1) : "");
    }

    public String entityFromMethod(String methodName) {
        if (methodName == null) {
            return null;
        }
        Matcher m = ENTITY_PATTERN.matcher(methodName);
        if (m.matches()) {
            return humanize(m.group(1));
        }
        return humanize(methodName);
    }

    public String conventionalSummary(String methodName, String httpMethod, String path) {
        if (methodName == null) {
            return null;
        }
        Matcher em = ENTITY_PATTERN.matcher(methodName);
        boolean matched = em.matches();
        String entity = matched ? humanize(em.group(1)) : humanize(methodName);
        String lower = methodName.toLowerCase();
        if (matched) {
            if (lower.startsWith("findpaginated") && lower.contains("byquery")) {
                return "Returns a page of " + entity + " matching the given criteria.";
            }
            if (lower.startsWith("find") && lower.contains("refsbyquery")) {
                return "Searches " + entity + " references using the given criteria.";
            }
            if (lower.startsWith("find") && lower.contains("byquery")) {
                return "Searches " + entity + " using the given criteria.";
            }
            if (lower.startsWith("find") && lower.contains("refbyid")) {
                return "Returns the reference of the " + entity + " with the given identifier.";
            }
            if (lower.startsWith("find") && lower.contains("refbyname")) {
                return "Returns the reference of the " + entity + " with the given name.";
            }
            if (lower.startsWith("find") && lower.contains("byid")) {
                return "Returns the " + entity + " with the given identifier.";
            }
            if (lower.startsWith("find") && lower.contains("byname")) {
                return "Returns the " + entity + " with the given name.";
            }
            if (lower.startsWith("find") && lower.contains("by")) {
                return "Searches " + entity + " using the given criteria.";
            }
            if (lower.startsWith("find") || lower.startsWith("get") || lower.startsWith("list")) {
                return "Returns " + entity + ".";
            }
            if (lower.startsWith("add") || lower.startsWith("create") || lower.startsWith("insert")) {
                return "Creates a new " + entity + ".";
            }
            if (lower.startsWith("update") || lower.startsWith("save") || lower.startsWith("modify")) {
                return "Updates the " + entity + ".";
            }
            if (lower.startsWith("remove") || lower.startsWith("delete") || lower.startsWith("clear")) {
                return "Deletes the " + entity + ".";
            }
            if (lower.startsWith("count")) {
                return "Returns the number of " + entity + ".";
            }
            if (lower.startsWith("exists")) {
                return "Checks whether the " + entity + " exists.";
            }
            if (lower.startsWith("check")) {
                return "Checks the " + entity + ".";
            }
            if (lower.startsWith("publish")) {
                return "Publishes the " + entity + ".";
            }
            if (lower.startsWith("unpublish")) {
                return "Unpublishes the " + entity + ".";
            }
            if (lower.startsWith("submit")) {
                return "Submits the " + entity + ".";
            }
            if (lower.startsWith("return")) {
                return "Returns the " + entity + ".";
            }
            if (lower.startsWith("upload")) {
                return "Uploads the " + entity + ".";
            }
            if (lower.startsWith("download")) {
                return "Downloads the " + entity + ".";
            }
            if (lower.startsWith("accept")) {
                return "Accepts the " + entity + ".";
            }
            if (lower.startsWith("reject")) {
                return "Rejects the " + entity + ".";
            }
            if (lower.startsWith("approve")) {
                return "Approves the " + entity + ".";
            }
            if (lower.startsWith("cancel")) {
                return "Cancels the " + entity + ".";
            }
            if (lower.startsWith("close")) {
                return "Closes the " + entity + ".";
            }
            if (lower.startsWith("open")) {
                return "Opens the " + entity + ".";
            }
            if (lower.startsWith("lock")) {
                return "Locks the " + entity + ".";
            }
            if (lower.startsWith("unlock")) {
                return "Unlocks the " + entity + ".";
            }
            if (lower.startsWith("assign")) {
                return "Assigns the " + entity + ".";
            }
            if (lower.startsWith("copy")) {
                return "Copies the " + entity + ".";
            }
            if (lower.startsWith("clone")) {
                return "Clones the " + entity + ".";
            }
            if (lower.startsWith("validate")) {
                return "Validates the " + entity + ".";
            }
            if (lower.startsWith("generate")) {
                return "Generates the " + entity + ".";
            }
            if (lower.startsWith("reset")) {
                return "Resets the " + entity + ".";
            }
            if (lower.startsWith("import")) {
                return "Imports the " + entity + ".";
            }
            if (lower.startsWith("export")) {
                return "Exports the " + entity + ".";
            }
            if (lower.startsWith("process")) {
                return "Processes the " + entity + ".";
            }
            if (lower.startsWith("compute")) {
                return "Computes the " + entity + ".";
            }
            if (lower.startsWith("calculate")) {
                return "Calculates the " + entity + ".";
            }
            if (lower.startsWith("apply")) {
                return "Applies the " + entity + ".";
            }
            if (lower.startsWith("withdraw")) {
                return "Withdraws the " + entity + ".";
            }
            if (lower.startsWith("decide")) {
                return "Decides the " + entity + ".";
            }
            if (lower.startsWith("archive")) {
                return "Archives the " + entity + ".";
            }
            if (lower.startsWith("restore")) {
                return "Restores the " + entity + ".";
            }
            if (lower.startsWith("activate")) {
                return "Activates the " + entity + ".";
            }
            if (lower.startsWith("deactivate")) {
                return "Deactivates the " + entity + ".";
            }
            if (lower.startsWith("enable")) {
                return "Enables the " + entity + ".";
            }
            if (lower.startsWith("disable")) {
                return "Disables the " + entity + ".";
            }
        }
        String l = entity.toLowerCase();
        if (methodName.endsWith("Formats") || methodName.endsWith("Stats")
                || methodName.endsWith("Options") || methodName.endsWith("Info")
                || methodName.endsWith("Details") || methodName.endsWith("Values")
                || methodName.endsWith("List")) {
            return "Returns the " + l + ".";
        }
        if (path != null && path.startsWith("/action/")) {
            return "Performs the " + humanize(methodName) + " action.";
        }
        return humanize(methodName) + ".";
    }

    private static class JavadocDoc {
        String summary;
        String description;
        String returnDescription;
        final Map<String, String> params = new LinkedHashMap<>();
    }

    private JavadocDoc javadoc(NodeWithJavadoc<?> node) {
        JavadocDoc d = new JavadocDoc();
        if (node == null) {
            return d;
        }
        Optional<Javadoc> jo = node.getJavadoc();
        if (!jo.isPresent()) {
            return d;
        }
        Javadoc j = jo.get();
        String desc = clean(j.getDescription().toText());
        if (desc != null && !desc.isEmpty()) {
            d.description = desc;
            d.summary = firstSentence(desc);
        }
        for (JavadocBlockTag t : j.getBlockTags()) {
            String content = clean(t.getContent().toText());
            if (t.getType() == JavadocBlockTag.Type.PARAM) {
                String name = t.getName().orElse(null);
                if (name != null) {
                    d.params.put(name, content);
                }
            } else if (t.getType() == JavadocBlockTag.Type.RETURN) {
                d.returnDescription = content;
            }
        }
        return d;
    }

    public static String firstSentence(String text) {
        if (text == null) {
            return null;
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return s;
        }
        Matcher m = FIRST_SENTENCE.matcher(s);
        if (m.find()) {
            return m.group(1).trim();
        }
        int nl = s.indexOf('\n');
        if (nl > 0) {
            return s.substring(0, nl).trim();
        }
        return s;
    }

    public static String clean(String text) {
        if (text == null) {
            return null;
        }
        String s = text;
        Matcher m = INLINE_TAG.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String replacement = m.group(1).trim();
            if (replacement.startsWith("#")) {
                replacement = replacement.substring(1);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        s = sb.toString();
        s = HTML_TAG.matcher(s).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&").replace("&quot;", "\"");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }
}
