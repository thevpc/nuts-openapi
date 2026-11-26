package net.thevpc.nuts.toolbox.noapi.service.docs;

import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.expr.*;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.toolbox.noapi.service.MFileInfo;
import net.thevpc.nuts.util.*;
import net.thevpc.nuts.lib.md.*;
import net.thevpc.nuts.toolbox.noapi.util.AppMessages;
import net.thevpc.nuts.toolbox.noapi.util.NoApiUtils;
import net.thevpc.nuts.toolbox.noapi.store.swagger.OpenApiParser;
import net.thevpc.nuts.toolbox.noapi.util._StringUtils;
import net.thevpc.nuts.toolbox.noapi.model.*;
import net.thevpc.nuts.collections.NMaps;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

public class MainMarkdownGenerator {
    private AppMessages msg;
    private Properties httpCodes = new Properties();
    private OpenApiParser openApiParser = new OpenApiParser();
    private int maxExampleInlineLength = 80;
    private Map<String,TypeInfo> usedTypes = new HashMap<>();
    /**
     * Keys ({@code method + " " + url}) of the operations that are rendered. A type cross
     * reference from a disabled operation is not part of the "used in" list.
     */
    private Set<String> enabledOperations = new LinkedHashSet<>();

    public MainMarkdownGenerator(AppMessages msg) {
        this.msg = msg;
        try (InputStream is = getClass().getResourceAsStream("/net/thevpc/nuts/toolbox/noapi/http-codes.properties")) {
            httpCodes.load(is);
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    public MdDocument createMarkdown(MFileInfo rmodel, NPath folder, List<String> defaultAdocHeaders) {
        MdDocumentBuilder doc = new MdDocumentBuilder();
        usedTypes.clear();
        List<String> options = new ArrayList<>(defaultAdocHeaders);
        if (folder.resolve("logo.png").exists()) {
            options.add(":title-logo-image: " + folder.resolve("logo.png").normalize().toAbsolute().toString());
        }
        doc.setProperty("headers", options.toArray(new String[0]));
        doc.setDate(LocalDate.now());
        doc.setSubTitle("RESTRICTED - INTERNAL");

        List<MdElement> all = new ArrayList<>();
        rmodel.vvars = OpenApiParser._fillVars(rmodel);

        all.add(MdFactory.endParagraph());
        String documentTitle = rmodel.model.getTitle();
        rmodel.templater = new Templater(rmodel.vvars.toMap());

        doc.setTitle(rmodel.templater.prepareString(documentTitle));
        String documentVersion = rmodel.model.getVersion();
        doc.setVersion(rmodel.templater.prepareString(documentVersion));

        all.add(MdFactory.title(1, rmodel.templater.prepareString(documentTitle)));
//        all.add(new MdImage(null,null,"Logo, 64,64","./logo.png"));
//        all.add(MdFactory.endParagraph());
//        all.add(MdFactory.seq(NoApiUtils.asText("API Reference")));
        _fillIntroduction(rmodel, all);
        _fillConfigVars(rmodel, all);
        _fillServerList(rmodel, all);
        _fillHeaders(rmodel, all);
        _fillSecuritySchemes(rmodel, all);
        _prepareSchemaTypes(rmodel);
        _fillApiPaths(rmodel, all);
        _fillSchemaTypes(rmodel, all);
        doc.setContent(MdFactory.seq(all));
        return doc.build();
    }

    public static class Templater {
        private Map<String, String> vars0;
        private NExprTemplate bashStyleTemplate;
        private NExprMutableContext declarations;

        public Templater(Map<String, String> vars0) {
            this.vars0 = vars0;
            declarations = NExprContextBuilder.of()
                    .declareBuiltins()
                    .declareVars((String varName, NExprContext context)->{
                        String u = vars0.get(varName);
                        if (u != null) {
                            return NOptional.of(NExprVar.ofVar(varName, u));
                        }
                        return NOptional.of(NExprVar.ofVar(varName, null));
                    })
                    .buildMutable();
        }

        public boolean evalBoolean(String enabled, boolean defaultValue) {
            if (enabled != null) {
                return NLiteral.of(prepareString(enabled)).asBoolean().orElse(defaultValue);
            }
            return defaultValue;
        }

        public String prepareString(String text) {
            if (bashStyleTemplate == null) {
                bashStyleTemplate = declarations.ofTemplate().withBashStyle();
            }
            return bashStyleTemplate.processString(text);
        }
    }

    private void _fillConfigVars(MFileInfo rmodel, List<MdElement> all) {
        String target = "your-company";
        rmodel.vvars.putDefault("config.target", target);
        List<MVar> configVars = OpenApiParser.loadConfigVars(null, rmodel, rmodel.vvars);
        if (configVars.isEmpty()) {
            return;
        }
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(2, msg.get("CONFIGURATION").get()));
        all.add(NoApiUtils.asText(
                NMsg.ofV(msg.get("section.config.master.body").get(), NMaps.of("name", target)
                ).toString()));
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(3, msg.get("CUSTOM_PARAMETER_LIST").get()));
        all.add(NoApiUtils.asText(
                NMsg.ofV(msg.get("section.config.master.customVars.body").get(), NMaps.of("name", target)
                ).toString()));
        all.add(MdFactory.endParagraph());

        for (MVar configVar : configVars) {
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(4, "<<" + configVar.getId() + ">> : " + configVar.getName()));
            all.add(NoApiUtils.asText(configVar.getDescription()));
            all.add(MdFactory.endParagraph());
            List<MExample> examples = configVar.getExamples();
            if (examples.size() == 1) {
                all.add(NoApiUtils.asText("The following is an example :"));
                MExample example = examples.get(0);
                if (!NBlankable.isBlank(example.description)) {
                    all.add(NoApiUtils.asTextTrimmed(example.description));
                }
                all.add(MdFactory.codeBacktick3("", rmodel.vvars.formatObject(example.value), false));
            } else if (examples.size() > 1) {
                all.add(NoApiUtils.asText("The following are some examples :"));
                int eIndex = 1;
                for (MExample example : examples) {
                    all.add(NoApiUtils.asText("Example " + eIndex));
                    if (!NBlankable.isBlank(example.description)) {
                        all.add(NoApiUtils.asTextTrimmed(example.description));
                    }
                    all.add(MdFactory.codeBacktick3("", rmodel.vvars.formatObject(example.value), false));
                    eIndex++;
                }
            }
        }
    }


    private void _fillIntroduction(MFileInfo rmodel, List<MdElement> all) {
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(2, msg.get("INTRODUCTION").get()));
        all.add(MdFactory.endParagraph());
        all.add(NoApiUtils.asText(NStringUtils.firstNonNull(rmodel.model.getDescription(), "").trim()));
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(3, msg.get("CONTACT").get()));
        all.add(NoApiUtils.asText(
                msg.get("section.contact.body").get()
        ));
        all.add(MdFactory.endParagraph());

        MContact contact = NOptional.of(rmodel.model.getContact()).orElseGet(MContact::new);
        all.add(MdFactory.table()
                .addColumns(
                        MdFactory.column().setName(msg.get("NAME").get()),
                        MdFactory.column().setName(msg.get("EMAIL").get()),
                        MdFactory.column().setName(msg.get("URL").get())
                )
                .addRows(
                        MdFactory.row().addCells(
                                NoApiUtils.asText(NStringUtils.strip(contact.name)),
                                NoApiUtils.asText(NStringUtils.strip(contact.email)),
                                NoApiUtils.asText(NStringUtils.strip(contact.url))
                        )
                ).build()
        );
        all.add(MdFactory.endParagraph());

        all.add(MdFactory.title(3, msg.get("CHANGES").get()));
        all.add(NoApiUtils.asText(
                msg.get("section.changes.body").get()
        ));
        all.add(MdFactory.endParagraph());

        MdTableBuilder changeLogTable = MdFactory.table()
                .addColumns(
                        MdFactory.column().setName(msg.get("DATE").get()),
                        MdFactory.column().setName(msg.get("VERSION").get()),
                        MdFactory.column().setName(msg.get("DESCRIPTION").get())
                );
        List<MChangeLog> changeLogs = rmodel.model.getChangeLogs().stream().filter(x -> rmodel.templater.evalBoolean(x.enabled, true)).collect(Collectors.toList());
        for (MChangeLog cl : changeLogs) {
            changeLogTable.addRows(
                    MdFactory.row().addCells(
                            NoApiUtils.asTextTrimmed(cl.date),
                            NoApiUtils.asTextTrimmed(cl.version),
                            NoApiUtils.asTextTrimmed(cl.title)
                    )
            );
        }

        all.add(changeLogTable.build());
        all.add(MdFactory.endParagraph());
        for (MChangeLog e : changeLogs) {
            all.add(MdFactory.title(4, "VERSION " + NStringUtils.strip(e.version) + " : " + NStringUtils.strip(e.title)));
            all.add(MdFactory.endParagraph());
            all.add(NoApiUtils.asText(
                    NStringUtils.strip(e.observations)
            ));
            all.add(MdFactory.endParagraph());
            for (String item : e.details) {
                all.add(MdFactory.ul(1, NoApiUtils.asTextTrimmed(item)));
            }
            all.add(MdFactory.endParagraph());
        }
    }

    private void _fillHeaders(MFileInfo rmodel, List<MdElement> all) {
        List<MHeader> headers = rmodel.model.getHeaders();
        if (!headers.isEmpty()) {
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(3, msg.get("HEADERS").get()));
            all.add(MdFactory.endParagraph());
            all.add(NoApiUtils.asText(msg.get("section.headers.body").get()));
            all.add(MdFactory.endParagraph());
            MdTableBuilder table = MdFactory.table()
                    .addColumns(
                            MdFactory.column().setName(msg.get("NAME").get()),
                            MdFactory.column().setName(msg.get("TYPE").get()),
                            MdFactory.column().setName(msg.get("DESCRIPTION").get())
                    );

            for (MHeader item : headers) {
                String k = NStringUtils.strip(item.name);
                k = k + (item.deprecated ? (" [" + msg.get("DEPRECATED").get() + "]") : "");
                k = k + requiredSuffix(item.required);
                table.addRows(
                        MdFactory.row().addCells(
                                MdFactory.codeBacktick3("", k),
                                MdFactory.codeBacktick3("", item.typeName),
                                NoApiUtils.asText(item.description)
                        )
                );
            }
            all.add(table.build());
        }
    }

    private void _fillSecuritySchemes(MFileInfo rmodel, List<MdElement> all) {
        // NObjectElement entries
        List<MSecurityScheme> securitySchemes = rmodel.model.getSecuritySchemes();
        if (!securitySchemes.isEmpty()) {
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(3, msg.get("SECURITY_AND_AUTHENTICATION").get()));
            all.add(MdFactory.endParagraph());
            all.add(NoApiUtils.asText(msg.get("section.security.body").get()));
            for (MSecurityScheme item : securitySchemes) {
//                String type = ee.value().asObject().get().getString("type").orElse("");
//                String description = ee.value().asObject().get().getString("description").orElse("");
//                String name = ee.value().asObject().get().getString("name").orElse("");
//                String in = ee.value().asObject().get().getString("in").orElse("");
//                String scheme = ee.value().asObject().get().getString("scheme").orElse("");
//                String bearerFormat = ee.value().asObject().get().getString("bearerFormat").orElse("");
                switch (item.type) {
                    case apiKey: {
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory.title(4, item.id + " (Api Key)"));
                        all.add(MdFactory.endParagraph());
                        all.add(NoApiUtils.asText(rmodel.vvars.format(item.description)));
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory
                                .table().addColumns(
                                        MdFactory.column().setName(msg.get("NAME").get()),
                                        MdFactory.column().setName(msg.get("IN").get())
                                )
                                .addRows(MdFactory.row()
                                        .addCells(
                                                MdFactory.codeBacktick3("",
                                                        rmodel.vvars.format(item.name)),
                                                MdFactory.codeBacktick3("",
                                                        rmodel.vvars.format(item.in.toUpperCase())
                                                )
                                        ))
                                .build()
                        );
                        break;
                    }
                    case http: {
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory.title(4, item.id + " (Http)"));
                        all.add(MdFactory.endParagraph());
                        all.add(NoApiUtils.asText(
                                rmodel.vvars.format(item.description)));
                        all.add(MdFactory
                                .table().addColumns(
                                        MdFactory.column().setName(msg.get("SCHEME").get()),
                                        MdFactory.column().setName(msg.get("BEARER").get())
                                )
                                .addRows(MdFactory.row()
                                        .addCells(
                                                NoApiUtils.asTextTrimmed(rmodel.vvars.format(item.scheme)),
                                                NoApiUtils.asTextTrimmed(rmodel.vvars.format(item.bearerFormat))
                                        ))
                                .build()
                        );
                        break;
                    }
                    case oauth2: {
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory.title(4, item.id + " (Oauth2)"));
                        all.add(MdFactory.endParagraph());
                        all.add(NoApiUtils.asTextTrimmed(rmodel.vvars.format(item.description)));
//                        all.add(MdFactory
//                                .table().addColumns(
//                                        MdFactory.column().setName("SCHEME"),
//                                        MdFactory.column().setName("BEARER")
//                                )
//                                .addRows(MdFactory.row()
//                                        .addCells(
//                                                asText(ee.getValue().asObject().getString("scheme")),
//                                                asText(ee.getValue().asObject().getString("bearerFormat"))
//                                        ))
//                        );
                        break;
                    }
                    case openIdConnect: {
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory.title(4, item.id + " (OpenId Connect)"));
                        all.add(MdFactory.endParagraph());
                        all.add(NoApiUtils.asText(item.description));
                        all.add(MdFactory
                                .table().addColumns(
                                        MdFactory.column().setName("URL")
                                )
                                .addRows(MdFactory.row()
                                        .addCells(
                                                NoApiUtils.asTextTrimmed(item.openIdConnectUrl)
                                        ))
                                .build()
                        );
                        break;
                    }
                    default: {
                        all.add(MdFactory.endParagraph());
                        all.add(MdFactory.title(4, item.id + " (" + item.typeName + ")"));
                        all.add(NoApiUtils.asText(rmodel.vvars.formatTrimmed(item.description)));
                    }
                }
            }
        }

    }


    /**
     * Computes the component schema types that are rendered and the set of rendered operations.
     *
     * <p>A schema that is referenced only by disabled operations is hidden. A schema that is used
     * by another rendered schema is kept (transitive closure), even when it has no direct enabled
     * operation reference. A schema that is not referenced by any operation at all is still shown,
     * because it is a declaration of the document and not tied to a disabled path.</p>
     */
    private void _prepareSchemaTypes(MFileInfo rmodel) {
        Map<String, TypeInfo> allTypes = rmodel.model.getTypesMap();
        Set<String> pathRoots = new LinkedHashSet<>();
        Set<String> enabledRoots = new LinkedHashSet<>();
        enabledOperations.clear();
        for (MPath path : rmodel.model.getPaths()) {
            if (path == null || path.calls == null) {
                continue;
            }
            for (MCall call : path.calls) {
                Set<String> refs = new LinkedHashSet<>();
                collectTypeRefs(call, refs);
                pathRoots.addAll(refs);
                if (rmodel.templater.evalBoolean(call.enabled, true)) {
                    enabledRoots.addAll(refs);
                    enabledOperations.add(operationKey(call.method, path.url));
                }
            }
        }
        Set<String> pathUsed = schemaClosure(allTypes, pathRoots);
        Set<String> enabledUsed = schemaClosure(allTypes, enabledRoots);
        Set<String> shown = new LinkedHashSet<>(enabledUsed);
        // declarations that are not used by any path are not hidden by a disabled path
        for (String name : allTypes.keySet()) {
            if (!pathUsed.contains(name)) {
                addSchemaClosure(name, allTypes, shown);
            }
        }
        usedTypes.clear();
        for (String name : shown) {
            TypeInfo type = allTypes.get(name);
            if (type != null) {
                usedTypes.put(name, type);
            }
        }
    }

    private static void collectTypeRefs(MCall call, Set<String> refs) {
        if (call == null) {
            return;
        }
        collectParamRefs(call.headerParameters, refs);
        collectParamRefs(call.queryParameters, refs);
        collectParamRefs(call.pathParameters, refs);
        if (call.requestBody != null && call.requestBody.contents != null) {
            for (MCall.Content content : call.requestBody.contents) {
                collectTypeRefs(content == null ? null : content.type, refs);
            }
        }
        if (call.responses != null) {
            for (MCall.Response response : call.responses) {
                if (response != null && response.contents != null) {
                    for (MCall.Content content : response.contents) {
                        collectTypeRefs(content == null ? null : content.type, refs);
                    }
                }
            }
        }
    }

    private static void collectParamRefs(List<MParam> params, Set<String> refs) {
        if (params == null) {
            return;
        }
        for (MParam param : params) {
            if (param != null) {
                collectTypeRefs(param.schema, refs);
            }
        }
    }

    private static void collectTypeRefs(TypeInfo type, Set<String> refs) {
        if (type == null) {
            return;
        }
        if (!NBlankable.isBlank(type.getRef())) {
            refs.add(type.getRef());
        }
        collectTypeRefs(type.getArrayComponentType(), refs);
        if (type.getFields() != null) {
            for (FieldInfo field : type.getFields()) {
                collectTypeRefs(field == null ? null : field.schema, refs);
            }
        }
    }

    private static Set<String> schemaClosure(Map<String, TypeInfo> allTypes, Set<String> roots) {
        Set<String> out = new LinkedHashSet<>();
        for (String root : roots) {
            addSchemaClosure(root, allTypes, out);
        }
        return out;
    }

    private static void addSchemaClosure(String name, Map<String, TypeInfo> allTypes, Set<String> out) {
        if (NBlankable.isBlank(name) || !out.add(name)) {
            return;
        }
        TypeInfo type = allTypes.get(name);
        if (type == null) {
            return;
        }
        Set<String> refs = new LinkedHashSet<>();
        collectTypeRefs(type, refs);
        for (String ref : refs) {
            addSchemaClosure(ref, allTypes, out);
        }
    }

    private static String operationKey(String method, String url) {
        return (method == null ? "" : method.trim().toLowerCase()) + " " + (url == null ? "" : url);
    }

    private boolean isEnabledTypeCrossRef(TypeCrossRef ref) {
        if (ref.getMethod() == null) {
            return true;
        }
        return enabledOperations.contains(operationKey(ref.getMethod(), ref.getUrl()));
    }

    private void _fillSchemaTypes(MFileInfo rmodel, List<MdElement> all) {
        Map<String, TypeInfo> allTypes = new LinkedHashMap<>(rmodel.model.getTypesMap());
        if (allTypes.isEmpty()) {
            return;
        }
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(2, msg.get("SCHEMA_TYPES").get()));
        for (Map.Entry<String, TypeInfo> entry : allTypes.entrySet()) {
            if (!usedTypes.containsKey(entry.getKey())) {
                // used only by disabled operations (or by a schema that is itself hidden)
                continue;
            }
            TypeInfo v = entry.getValue();
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(3, entry.getKey()
                    + (v.isDeprecated() ? (" [" + msg.get("DEPRECATED").get() + "]") : "")));
            String d1 = v.getDescription();
            String d2 = v.getSummary();
            if (!NBlankable.isBlank(d1) && !NBlankable.isBlank(d2)) {
                all.add(NoApiUtils.asText(d1));
                all.add(MdFactory.text(". "));
                all.add(NoApiUtils.asText(d2));
                if (!NBlankable.isBlank(d2) && !d2.endsWith(".")) {
                    all.add(MdFactory.text("."));
                }
            } else if (!NBlankable.isBlank(d1)) {
                all.add(NoApiUtils.asText(d1));
                if (!NBlankable.isBlank(d1) && !d1.endsWith(".")) {
                    all.add(MdFactory.text("."));
                }
            } else if (!NBlankable.isBlank(d2)) {
                all.add(NoApiUtils.asText(d2));
                if (!NBlankable.isBlank(d2) && !d2.endsWith(".")) {
                    all.add(NoApiUtils.asText("."));
                }
            }
            List<TypeCrossRef> types = rmodel.model.getTypeCrossRefs().stream()
                    .filter(x -> x.getType().equals(v.getName()))
                    .filter(this::isEnabledTypeCrossRef)
                    .distinct()
                    .collect(Collectors.toList());
            if (types.size() > 0) {
                all.add(MdFactory.endParagraph());
                all.add(NoApiUtils.asText(msg.get("ThisTypeIsUsedIn").get()));
                all.add(MdFactory.endParagraph());
                for (TypeCrossRef type : types) {
                    all.add(MdFactory.ul(1,
                            MdFactory.ofListOrEmpty(
                                    new MdElement[]{
                                            MdFactory.codeBacktick3("", type.getUrl()),
                                            NoApiUtils.asText(" (" + type.getLocation() + ")"),
                                    }
                            )
                    ));
                }
                all.add(MdFactory.endParagraph());
            }

            if ("object".equals(v.getType())) {
                MdTableBuilder mdTableBuilder = MdFactory.table().addColumns(
                        MdFactory.column().setName(msg.get("NAME").get()),
                        MdFactory.column().setName(msg.get("TYPE").get()),
                        MdFactory.column().setName(msg.get("DESCRIPTION").get()),
                        MdFactory.column().setName(msg.get("EXAMPLE").get())
                );
                for (FieldInfo p : v.getFields()) {
                    mdTableBuilder.addRows(
                            MdFactory.row().addCells(
                                    NoApiUtils.asText(p.name + (p.deprecated ? (" [" + msg.get("DEPRECATED").get() + "]") : "")),
                                    codeElementTypeInfo(p.schema, false, requiredSuffix(p.required),rmodel, msg),
                                    NoApiUtils.asText(p.description == null ? "" : p.description.trim()),
                                    NoApiUtils.jsonTextElementInlined(p.examples.isEmpty() ? null : p.examples.get(0).value)
                            )
                    );
                }
                all.add(mdTableBuilder.build());
            } else {
                // enums, primitives, arrays, references, … are schema types too; show their type
                // expression (an enum includes its allowed values)
                all.add(MdFactory.endParagraph());
                all.add(NoApiUtils.asText(msg.get("TYPE").get() + ": "));
                all.add(codeElementTypeInfo(v, false, "", rmodel, msg));
            }
            for (MExample example : v.getExamples()) {
                if (!NBlankable.isBlank(example.value)) {
                    all.add(MdFactory.endParagraph());
                    all.add(NoApiUtils.asText(msg.get("EXAMPLE").get()));
                    all.add(NoApiUtils.asText(":"));
                    all.add(MdFactory.endParagraph());
                    all.add(NoApiUtils.jsonTextElement(example.value));
                }
            }
        }
    }


    private void _fillApiPaths(MFileInfo rmodel, List<MdElement> all) {
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(2, msg.get("API_PATHS").get()));
        List<MPath> paths = rmodel.model.getPaths();
        // Operation-level 'enabled' (condensed TSON) and legacy path-level 'enabled' (JSON/YAML).
        // Path-level 'enabled' was already propagated to each call when the model was built, so
        // filtering the calls and dropping empty paths gives identical behaviour for both layouts.
        paths = paths.stream().map(x -> {
            x.calls = x.calls.stream()
                    .filter(c -> rmodel.templater.evalBoolean(c.enabled, true))
                    .collect(Collectors.toList());
            return x;
        }).filter(x -> !x.calls.isEmpty()).collect(Collectors.toList());
        int apiSize = paths.size();
        all.add(NoApiUtils.asText(NMsg.ofV(msg.get("API_PATHS.body").get(), NMaps.of("apiSize", apiSize)).toString()));

        LinkedHashMap<String, List<CallRef>> groups = new LinkedHashMap<>();
        boolean grouped = false;
        for (MPath path : paths) {
            for (MCall call : path.calls) {
                String group = firstTag(call);
                if (group != null) {
                    grouped = true;
                } else {
                    group = "Other";
                }
                groups.computeIfAbsent(group, k -> new ArrayList<>()).add(new CallRef(path, call));
            }
        }

        all.add(MdFactory.endParagraph());
        if (grouped) {
            all.add(NoApiUtils.asText(msg.get("API_PATHS.text").get()));
            all.add(MdFactory.endParagraph());
            for (Map.Entry<String, List<CallRef>> e : groups.entrySet()) {
                all.add(MdFactory.ul(1, NoApiUtils.asText(e.getKey()
                        + " (" + e.getValue().size() + " operations)")));
            }
            for (Map.Entry<String, List<CallRef>> e : groups.entrySet()) {
                all.add(MdFactory.endParagraph());
                all.add(MdFactory.title(2, e.getKey()));
                String description = rmodel.model.getTagDescriptions().get(e.getKey());
                if (!NBlankable.isBlank(description)) {
                    all.add(NoApiUtils.asText(description));
                    all.add(MdFactory.endParagraph());
                }
                for (CallRef ref : e.getValue()) {
                    all.add(MdFactory.ul(1, MdFactory.codeBacktick3("",
                            NStringUtils.strip(ref.call.method).toUpperCase() + " " + NStringUtils.strip(ref.path.url))));
                }
                for (CallRef ref : e.getValue()) {
                    _fillApiPathMethod(rmodel, ref.call, ref.path, all);
                }
            }
        } else {
            for (MPath path : paths) {
                all.add(MdFactory.ul(1, MdFactory.codeBacktick3("", path.url)));
            }
            all.add(MdFactory.endParagraph());
            all.add(NoApiUtils.asText(msg.get("API_PATHS.text").get()));
            for (MPath path : paths) {
                for (MCall call : path.calls) {
                    _fillApiPathMethod(rmodel, call, path, all);
                }
            }
        }
    }

    private static class CallRef {
        final MPath path;
        final MCall call;

        CallRef(MPath path, MCall call) {
            this.path = path;
            this.call = call;
        }
    }

    private String firstTag(MCall call) {
        if (call != null && call.tags != null) {
            for (String tag : call.tags) {
                if (!NBlankable.isBlank(tag)) {
                    return tag;
                }
            }
        }
        return null;
    }

    private void _fillServerList(MFileInfo rmodel, List<MdElement> all) {
        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(3, "SERVER LIST"));
        all.add(NoApiUtils.asText(
                msg.get("section.serverlist.body").get()
        ));
        for (MServer srv : rmodel.model.getServers()) {
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(4, rmodel.vvars.formatTrimmed(srv.url)));
            all.add(NoApiUtils.asText(rmodel.vvars.formatTrimmed(srv.description)));
            if (!srv.variables.isEmpty()) {
                MdTableBuilder mdTableBuilder = MdFactory.table().addColumns(
                        MdFactory.column().setName("NAME"),
                        MdFactory.column().setName("SPEC"),
                        MdFactory.column().setName("DESCRIPTION")
                );
                for (MVar item : srv.variables) {
                    mdTableBuilder.addRows(
                            MdFactory.row().addCells(
                                    NoApiUtils.asText(item.name),
                                    //                                asText(variables.getValue().asObject().getString("enum")),
                                    NoApiUtils.asText(rmodel.vvars.format(item.value)),
                                    NoApiUtils.asText(rmodel.vvars.format(item.description))
                            )
                    );
                }
                all.add(mdTableBuilder.build());
            }
        }
    }


    private String getSmartTypeName(NObjectElement obj) {
        String e = _StringUtils.nvl(obj.get("type").flatMap(x -> x.asStringValue()).orNull(), "string");
        if ("array".equals(e)) {
            NObjectElement items = obj.getObject("items").orNull();
            if (items != null) {
                return getSmartTypeName(items) + "[]";
            } else {
                return e;
            }
        } else {
            return e;
        }
    }

    private void _fillApiPathMethodParam(List<MParam> headerParameters, List<MdElement> all) {
        MdTable tab = new MdTable(
                new MdColumn[]{
                        new MdColumn(NoApiUtils.asText(msg.get("NAME").get()), MdHorizontalAlign.LEFT),
                        new MdColumn(NoApiUtils.asText(msg.get("TYPE").get()), MdHorizontalAlign.LEFT),
                        new MdColumn(NoApiUtils.asText(msg.get("DESCRIPTION").get()), MdHorizontalAlign.LEFT),
                        new MdColumn(NoApiUtils.asText(msg.get("EXAMPLE").get()), MdHorizontalAlign.LEFT)
                },
                headerParameters.stream().map(
                        obj -> {
                            String name = obj.name;
                            String type = obj.smartTypeName
                                    + requiredSuffix(obj.required);
                            return new MdRow(
                                    new MdElement[]{
                                            MdFactory.codeBacktick3("", _StringUtils.nvl(name, "unknown")
                                                    + (obj.deprecated ? (" [" + msg.get("DEPRECATED").get() + "]") : "")
                                            ),
                                            MdFactory.codeBacktick3("", type),
                                            NoApiUtils.asTextTrimmed(obj.description),
                                            NoApiUtils.jsonTextElementInlined(obj.description),
                                    }, false
                            );
                        }
                ).toArray(MdRow[]::new)
        );
        all.add(tab);
    }

    private String requiredSuffix(NObjectElement obj) {
        return requiredSuffix(obj.getBooleanValue("required").orElse(false));
    }

    private String requiredSuffix(boolean obj) {
        return obj ? (" [" + msg.get("REQUIRED").get() + "]") : (" [" + msg.get("OPTIONAL").get() + "]");
    }

    private void _fillApiPathMethod(MFileInfo rmodel, MCall call, MPath path, List<MdElement> all) {

        String nsummary = NStringUtils.firstNonBlank(call.summary, path.summary);
        String ndescription = NStringUtils.firstNonBlank(call.description, path.description);
        all.add(MdFactory.endParagraph());
        String method = NStringUtils.strip(call.method).toUpperCase();
        String url = NStringUtils.strip(path.url);
        all.add(MdFactory.title(3, method + " " + url
                + (call.deprecated ? (" [" + msg.get("DEPRECATED").get() + "]") : "")));
        all.add(NoApiUtils.asText(nsummary));
        if (!NBlankable.isBlank(nsummary) && !nsummary.endsWith(".")) {
            all.add(NoApiUtils.asText("."));
        }
        all.add(MdFactory.endParagraph());
        all.add(
                MdFactory.codeBacktick3("", "[" + method + "] " + url)
        );
        all.add(MdFactory.endParagraph());
        if (ndescription != null) {
            all.add(NoApiUtils.asText(ndescription));
            if (!NBlankable.isBlank(ndescription) && !ndescription.endsWith(".")) {
                all.add(NoApiUtils.asText("."));
            }
            all.add(MdFactory.endParagraph());
        }
        boolean withRequestHeaderParameters = !call.headerParameters.isEmpty();
        boolean withRequestPathParameters = !call.pathParameters.isEmpty();
        boolean withRequestQueryParameters = !call.queryParameters.isEmpty();
        boolean withRequestBody = (call.requestBody != null);
        if (
                withRequestHeaderParameters
                        || !call.queryParameters.isEmpty()
                        || withRequestPathParameters
                        || (call.requestBody != null)

        ) {
            all.add(MdFactory.endParagraph());
            all.add(MdFactory.title(4, msg.get("REQUEST").get()));

            // paragraph details the expected request parameters and body to be provided by the caller

            if ((
                    (withRequestHeaderParameters ? 1 : 0) +
                            (withRequestQueryParameters ? 1 : 0) +
                            (withRequestPathParameters ? 1 : 0) +
                            (withRequestBody ? 1 : 0)
            ) > 1) {
                all.add(NoApiUtils.asText(msg.get("endpoint.info.1").get()));
            } else if (withRequestHeaderParameters) {
                all.add(NoApiUtils.asText(msg.get("endpoint.info.2").get()));
            } else if (withRequestQueryParameters) {
                all.add(NoApiUtils.asText(msg.get("endpoint.info.3").get()));
            } else if (withRequestPathParameters) {
                all.add(NoApiUtils.asText(msg.get("endpoint.info.4").get()));
            } else if (withRequestBody) {
                all.add(NoApiUtils.asText(msg.get("endpoint.info.5").get()));
            }

            if (withRequestHeaderParameters) {
                all.add(MdFactory.endParagraph());
                all.add(MdFactory.title(5, msg.get("HEADER_PARAMETERS").get()));
                _fillApiPathMethodParam(call.headerParameters, all);
            }
            if (withRequestPathParameters) {
                all.add(MdFactory.endParagraph());
                all.add(MdFactory.title(5, msg.get("PATH_PARAMETERS").get()));
                _fillApiPathMethodParam(call.pathParameters, all);
            }
            if (withRequestQueryParameters) {
                all.add(MdFactory.endParagraph());
                all.add(MdFactory.title(5, msg.get("QUERY_PARAMETERS").get()));
                _fillApiPathMethodParam(call.queryParameters, all);
            }
            if (withRequestBody) {
                boolean required = call.requestBody.required;
                String desc = call.requestBody.description;
                for (MCall.Content content : call.requestBody.contents) {
                    all.add(MdFactory.endParagraph());
                    all.add(MdFactory.title(5, msg.get("REQUEST_BODY").get() + " - " + content.getContentType() +
                            requiredSuffix(required)));
                    all.add(NoApiUtils.asText(desc));
                    if (!NBlankable.isBlank(desc) && !desc.endsWith(".")) {
                        all.add(MdFactory.text("."));
                    }
                    TypeInfo o = content.type;
                    if (o!=null && o.getRef() != null) {
//                        all.add(MdFactory.endParagraph());
//                        all.add(MdFactory.title(5, "REQUEST TYPE - " + o.ref));
                        all.add(NoApiUtils.asText(" "));
                        all.add(NoApiUtils.asText(NMsg.ofV(msg.get("requestType.info").get(), NMaps.of("type", o.getRef())).toString()));

                        MdTable tab = new MdTable(
                                new MdColumn[]{
                                        new MdColumn(NoApiUtils.asText(msg.get("NAME").get()), MdHorizontalAlign.LEFT),
                                        new MdColumn(NoApiUtils.asText(msg.get("TYPE").get()), MdHorizontalAlign.LEFT),
                                        new MdColumn(NoApiUtils.asText(msg.get("DESCRIPTION").get()), MdHorizontalAlign.LEFT),
//                                        new MdColumn(NoApiUtils.asText(msg.get("EXAMPLE").get()), MdHorizontalAlign.LEFT)
                                },
                                new MdRow[]{
                                        new MdRow(
                                                new MdElement[]{
                                                        MdFactory.codeBacktick3("", "request-body"),
                                                        codeElementTypeInfo(o,true,"",rmodel, msg),
                                                        NoApiUtils.asTextTrimmed(content.description),
//                                                        jsonTextElementInlined(example),
                                                }, false
                                        )
                                }

                        );
                        all.add(tab);
                        if (content.examples.size() == 1) {
                            all.add(MdFactory.text(msg.get("request.body.example.intro").get()));
                            all.add(MdFactory.text(":\n"));
                            MExample example = content.examples.get(0);
                            if (!NBlankable.isBlank(example.description)) {
                                all.add(NoApiUtils.asTextTrimmed(example.description));
                            }
                            all.add(NoApiUtils.jsonTextElement(example.value));
                        } else if (content.examples.size() > 1) {
                            all.add(MdFactory.text(msg.get("request.body.example.intro.multi").get()));
                            all.add(MdFactory.text(":\n"));
                            int eIndex = 1;
                            for (MExample example : content.examples) {
                                all.add(NoApiUtils.asText("Example " + eIndex));
                                all.add(MdFactory.text(":\n"));
                                if (!NBlankable.isBlank(example.description)) {
                                    all.add(NoApiUtils.asTextTrimmed(example.description));
                                }
                                all.add(NoApiUtils.jsonTextElement(example.value));
                                eIndex++;
                            }
                        }
                    } else if(o!=null) {
                        if(o.getFields().isEmpty()) {
                            all.add(MdFactory.endParagraph());
                            all.add(codeElementTypeInfo(o, true, "",rmodel, msg));
                        }else {
//                        all.add(MdFactory.endParagraph());
//                        all.add(MdFactory.title(5, "REQUEST TYPE - " + o.ref));
                            all.add(MdFactory.endParagraph());
                            all.add(NoApiUtils.asText(NMsg.ofV(msg.get("requestType.info.here").get(), NMaps.of("type", userNameForContentType(content.getContentType()))).toString()));

                            MdTable tab = new MdTable(
                                    new MdColumn[]{
                                            new MdColumn(NoApiUtils.asText(msg.get("NAME").get()), MdHorizontalAlign.LEFT),
                                            new MdColumn(NoApiUtils.asText(msg.get("TYPE").get()), MdHorizontalAlign.LEFT),
                                            new MdColumn(NoApiUtils.asText(msg.get("DESCRIPTION").get()), MdHorizontalAlign.LEFT),
//                                        new MdColumn(NoApiUtils.asText(msg.get("EXAMPLE").get()), MdHorizontalAlign.LEFT)
                                    },
                                    o.getFields().stream()
                                            .map(x->
                                                            new MdRow(

                                                                    new MdElement[]{
                                                                            MdFactory.codeBacktick3("", x.name),
                                                                            codeElementTypeInfo(x.schema,false,"",rmodel,msg),
                                                                            NoApiUtils.asTextTrimmed(x.description),
//                                                        jsonTextElementInlined(example),
                                                                    }, false
                                                            )
                                            ).toArray(MdRow[]::new)
                            );
                            all.add(tab);
                            if (content.examples.size() == 1) {
                                all.add(MdFactory.text(msg.get("request.body.example.intro").get()));
                                all.add(MdFactory.text(":\n"));
                                MExample example = content.examples.get(0);
                                if (!NBlankable.isBlank(example.description)) {
                                    all.add(NoApiUtils.asTextTrimmed(example.description));
                                }
                                all.add(NoApiUtils.jsonTextElement(example.value));
                            } else if (content.examples.size() > 1) {
                                all.add(MdFactory.text(msg.get("request.body.example.intro.multi").get()));
                                all.add(MdFactory.text(":\n"));
                                int eIndex = 1;
                                for (MExample example : content.examples) {
                                    all.add(NoApiUtils.asText("Example " + eIndex));
                                    all.add(MdFactory.text(":\n"));
                                    if (!NBlankable.isBlank(example.description)) {
                                        all.add(NoApiUtils.asTextTrimmed(example.description));
                                    }
                                    all.add(NoApiUtils.jsonTextElement(example.value));
                                    eIndex++;
                                }
                            }
                        }
                    }
                }
            }
        }

        all.add(MdFactory.endParagraph());
        all.add(MdFactory.title(4, msg.get("RESPONSE").get()));
        all.add(NoApiUtils.asText(NMsg.ofV(msg.get("section.response.body").get(), NMaps.of("path", url)).toString()));
        for (MCall.Response response : call.responses) {
            all.add(MdFactory.endParagraph());
            String codeDescription = evalCodeDescription(response.code);
            all.add(MdFactory.title(5, msg.get("STATUS_CODE").get() + " - " + response.code
                    + (NBlankable.isBlank(codeDescription) ? "" : (" - " + codeDescription))
            ));
            String description = response.description;
            all.add(NoApiUtils.asText(description));
            if (!NBlankable.isBlank(description) && !description.endsWith(".")) {
                all.add(MdFactory.text("."));
            }
            for (MCall.Content content : response.contents) {
                all.add(MdFactory.endParagraph());
                if(content.type.getFields().isEmpty()) {
                    all.add(MdFactory.table()
                            .addColumns(
                                    MdFactory.column().setName(msg.get("RESPONSE_MODEL").get()),
                                    MdFactory.column().setName(msg.get("RESPONSE_TYPE").get())//,
                            )
                            .addRows(MdFactory.row().addCells(
                                    NoApiUtils.asText(content.getContentType()),
                                    codeElementTypeInfo(content.type,false,"",rmodel,msg)
                            ).build())
                            .build()
                    );
                }else{
                    all.add(MdFactory.table()
                            .addColumns(
                                    MdFactory.column().setName(msg.get("RESPONSE_MODEL").get()),
                                    MdFactory.column().setName(msg.get("RESPONSE_TYPE").get())//,
                            )
                            .addRows(content.type.getFields().stream().map(x->
                                    MdFactory.row().addCells(
                                            NoApiUtils.asText(content.getContentType()),
                                            codeElementTypeInfo(x.schema,false,"",rmodel,msg)
                                    ).build()
                            ).toArray(MdRow[]::new))
                            .build()
                    );
                }

                all.add(MdFactory.endParagraph());
                List<MExample> examples = content.type.getExamples().stream().filter(x -> !NBlankable.isBlank(x) && !NBlankable.isBlank(x.value)).distinct().collect(Collectors.toList());
                if (!examples.isEmpty()) {
                    for (int i = 0; i < examples.size(); i++) {
                        MExample example = examples.get(0);
                        if (i == 0) {
                            all.add(MdFactory.text(msg.get("response.body.example.intro").get()));
                        } else {
                            all.add(MdFactory.text(msg.get("response.body.example.intro.other").get()));
                        }
                        all.add(MdFactory.text(":\n"));
                        all.add(NoApiUtils.jsonTextElement(example.value));
                    }
                }
            }
        }

    }

    private String userNameForContentType(String contentType) {
        contentType=NStringUtils.strip(contentType);
        switch (contentType) {
            case "application/json":{
                return "JSON";
            }
            case "application/xml":{
                return "XML";
            }
            case "application/x-www-form-urlencoded":{
                return "URL Encoded";
            }
            case "text/plain":{
                return "Text";
            }
            case "application/octet-stream":{
                return "Byte Array";
            }
            case "text/csv":{
                return "CSV";
            }
            case "application/pdf":{
                return "PDF";
            }
            case "":{
                return "Custom";
            }
        }
        return NNameFormat.TITLE_NAME.format(contentType.toLowerCase().replace("/"," "));
    }


    private String evalCodeDescription(String s) {
        if (s == null) {
            return "";
        }

        String c = httpCodes.getProperty(s.trim());
        if (c != null) {
            return c;
        }
        return "";
    }

    public MdElement codeElementTypeInfo(TypeInfo type, boolean includeDesc,String extra,MFileInfo rmodel,AppMessages msg) {
        markAsUsedType(type,rmodel);
        return NoApiUtils.codeElementTypeInfo(type,includeDesc,extra,msg);
    }
    private void markAsUsedType(TypeInfo type,MFileInfo rmodel){
        if(type==null){
            return;
        }
        Map<String, TypeInfo> tm = rmodel.model.getTypesMap();
        if(type.getRef()!=null) {
            usedTypes.put(type.getRef(), type);
        }
        TypeInfo a = type.getArrayComponentType();
        if(a!=null){
            markAsUsedType(a,rmodel);
        }
        for (FieldInfo field : type.getFields()) {
            markAsUsedType(field.schema,rmodel);
        }
    }

}
