package net.thevpc.nuts.toolbox.noapi.store.swagger;

import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NIllegalArgumentException;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.toolbox.noapi.model.*;
import net.thevpc.nuts.toolbox.noapi.store.NoApiStore;
import net.thevpc.nuts.toolbox.noapi.util._StringUtils;
import net.thevpc.nuts.util.*;

import java.io.*;
import java.util.*;
import java.util.stream.Collectors;

public class SwaggerStore implements NoApiStore {

    @Override
    public MStoreModel loadStoreModel(NElement apiElement) {
        List<TypeCrossRef> typeCrossRefs = new ArrayList<>();
        MStoreModel mStoreModel = new MStoreModel();
        mStoreModel.setTitle(getTitle(apiElement).orNull());
        mStoreModel.setVersion(getVersion(apiElement).orNull());
        mStoreModel.setMultiDocuments(getMultiDocuments(apiElement));
        mStoreModel.setId(getId(apiElement));
        mStoreModel.setVariables(findVariables(apiElement));
        mStoreModel.setConfigVariables(findConfigVariables(apiElement));
        mStoreModel.setDescription(getDescription(apiElement).orNull());
        mStoreModel.setConfigDescription(getConfigDescription(apiElement).orNull());
        mStoreModel.setContact(getContact(apiElement).orNull());
        mStoreModel.setChangeLogs(findChangeLogs(apiElement));
        mStoreModel.setHeaders(findHeaders(apiElement, typeCrossRefs));
        mStoreModel.setSecuritySchemes(findSecuritySchemes(apiElement));
        mStoreModel.setServers(findServers(apiElement));
        mStoreModel.setTypesMap(findTypesMap(apiElement));
        mStoreModel.setPaths(findPaths(apiElement, typeCrossRefs));
        mStoreModel.setTagDescriptions(findTagDescriptions(apiElement));
        mStoreModel.setTypeCrossRefs(typeCrossRefs);
        return mStoreModel;
    }


    @Override
    public MConf loadConfigFile(NElement root) {
        NObjectElement obj = root.asObject().get();
        MConf c = new MConf();
        c.targetName = obj.getStringValue("target-name").orElse("");
        c.targetId = obj.getStringValue("target-id").orElse("");
        c.documentId = obj.getStringValue("openapi-document-id").orElse("");
        c.version = obj.getStringValue("version").orElse("");
        c.observations = obj.getStringValue("observations").orElse("");
        c.variables = new ArrayList<>();
        for (NPairElement srv : obj.getObjectByPath("variables").orElse(NObjectElement.ofEmpty()).pairs()) {
            String id = srv.key().asStringValue().get();
            String value = srv.value().asObject().get().getStringValue("value").get();
            String observations = srv.value().asObject().get().getStringValue("observations").get();
            c.variables.add(new MVar(id, id, id, new MExample[0], value, observations));
        }
        return c;
    }


    public Map<Object, Object> loadVars(String varsPath) {
        if (!NBlankable.isNonBlank(varsPath)) {
            if (NPath.of(varsPath).isRegularFile()) {
                return NElementReader.ofJson().read(NPath.of(varsPath), Map.class);
            } else if (NPath.of(varsPath + ".json").isRegularFile()) {
                return NElementReader.ofJson().read(NPath.of(varsPath + ".json"), Map.class);
            } else {
                return new HashMap<>();
            }
        }
        return new HashMap<>();
    }


    public NOptional<String> getVersion(NElement apiElement) {
        return _info(apiElement).getStringValue("version");
    }


    public NOptional<String> getDescription(NElement apiElement) {
        return _info(apiElement).getStringValue("description");
    }


    public NOptional<String> getConfigDescription(NElement apiElement) {
        return _info(apiElement).getByPath("custom", "config", "description").map(NElement::asLiteral).flatMap(NLiteral::asString);
    }


    public NOptional<MContact> getContact(NElement apiElement) {
        NOptional<NObjectElement> c = _info(apiElement).getObject("contact");
        if (!c.isPresent()) {
            return NOptional.ofNamedEmpty("No contact found");
        }
        NObjectElement contact = c.orElse(NObjectElement.ofEmpty());
        MContact m = new MContact();
        m.email = contact.getStringValue("email").orElse("");
        m.url = contact.getStringValue("url").orElse("");
        m.name = contact.getStringValue("name").orElse("");
        return NOptional.of(m);
    }

    private NObjectElement _info(NElement apiElement) {
        return apiElement.asObject().get().getObject("info").orElse(NElement.ofObject());
    }


    public NOptional<String> getTitle(NElement apiElement) {
        return _info(apiElement).getStringValue("title");
    }

    public List<DocItemInfo> getMultiDocuments(NElement apiElement) {
        NObjectElement multiDocument = apiElement.asObject().get().getObjectByPath("custom", "multi-document").orElse(NElement.ofObject());
        List<DocItemInfo> docInfos = new ArrayList<>();
        for (NPairElement entry : multiDocument.pairs()) {
            DocItemInfo d = new DocItemInfo();
            d.id = entry.key().asStringValue().get();
            d.raw = entry.value().asObject().orElse(NElement.ofObject());
            for (NPairElement nPairElement : d.raw.get("variables").orElse(NElement.ofObject()).asObject().get().pairs()) {
                d.vars.put(String.valueOf(nPairElement.key()), String.valueOf(nPairElement.value()));
            }
            docInfos.add(d);
        }
        return docInfos;
    }


    public String getId(NElement apiElement) {
        return _root(apiElement).getByPath("custom", "openapi-document-id").map(NElement::asLiteral).flatMap(NLiteral::asString).get();
    }


    public List<MVar> findConfigVariables(NElement apiElement) {
        List<MVar> all = new ArrayList<>();
        for (NPairElement srv : apiElement.asObject().get().getObjectByPath("custom", "config", "variables").orElse(NObjectElement.ofEmpty()).pairs()) {
            String id = srv.key().asStringValue().get();
            String name = (srv.value().asObject().get().getStringValue("name").get());
            NElement example = (srv.value().asObject().get().get("example").orNull());
            String description = (srv.value().asObject().get().getStringValue("description").get());

            all.add(new MVar(id, name, description, example == null ? new MExample[0] : new MExample[]{new MExample(null, example)}, null, null));
        }
        return all;
    }


    public List<MVar> findVariables(NElement apiElement) {
        List<MVar> all = new ArrayList<>();
        for (NPairElement srv : apiElement.asObject().get().getObjectByPath("custom", "variables").orElse(NObjectElement.ofEmpty()).pairs()) {
            String name = srv.key().asStringValue().get();
            String value = (srv.value().asStringValue().get());
            all.add(new MVar(name, name, name, new MExample[0], value, null));
        }
        return all;
    }


    public List<MChangeLog> findChangeLogs(NElement apiElement) {
        NArrayElement changeLog = _info(apiElement).getArray("changes").orElse(NArrayElement.ofEmpty());
        return changeLog.stream().map(x -> {
            NObjectElement o = x.asObject().get();
            MChangeLog m = new MChangeLog(
                    o.getStringValue("date").orElse(""),
                    o.getStringValue("version").orElse(""),
                    o.getStringValue("title").orElse(""),
                    o.getStringValue("observations").orElse(""),
                    o.getStringValue("enabled").orElse("")
            );
            for (NElement item : o.getArray("details").orElse(NArrayElement.ofEmpty())) {
                m.details.add(item.asStringValue().get());
            }
            return m;
        }).collect(Collectors.toList());
    }


    public List<MHeader> findHeaders(NElement apiElement, List<TypeCrossRef> typeCrossRefs) {
        NObjectElement components = _root(apiElement).getObject("components").orElse(NObjectElement.ofEmpty());
        return _parseHeaderList(components.getObject("headers").orElse(NObjectElement.ofEmpty()), typeCrossRefs);
    }

    private List<MHeader> _parseHeaderList(NElement rr, List<TypeCrossRef> typeCrossRefs) {
        return _parseHeaderList(rr.asObject().orElse(NObjectElement.ofEmpty()).stream().collect(Collectors.toList()), null, "Header", typeCrossRefs);
    }

    private List<MHeader> _parseHeaderList(List<NElement> rr, String url, String paramType, List<TypeCrossRef> typeCrossRefs) {
        List<MHeader> all = new ArrayList<>();
        for (NElement item : rr) {
            NPairElement ee = item.asPair().get();
            MHeader h = new MHeader();
            h.name = ee.key().toString();
            NObjectElement vobj = ee.value().asObject().get();
            h.deprecated = vobj.getBooleanValue("deprecated").orElse(false);
            h.required = vobj.getBooleanValue("required").orElse(false);
            h.typeName = vobj.getStringValue("type")
                    .orElseGetOptionalFrom(() ->
                            vobj.getObject("schema")
                                    .orElse(NObjectElement.ofEmpty())
                                    .getStringValue("type")
                    )
                    .orElse("");
            h.description = vobj.getStringValue("description").orElse("");
            NElement example = vobj.get("example").orNull();
            if (example != null) {
                h.examples.add(new MExample(null, example));
            }
            h.smartTypeName = getSmartTypeName(vobj);
            if (url != null) {
                typeCrossRefs.add(new TypeCrossRef(
                        h.typeName, url, paramType
                ));
            }
            all.add(h);
        }
        return all;
    }

    private List<MParam> _parseParamList(List<NElement> rr, Map<String, TypeInfo> allTypes,
                                        String method, String url, String paramType, List<TypeCrossRef> typeCrossRefs) {
        List<MParam> all = new ArrayList<>();
        for (NElement item : rr) {
            MParam h = new MParam();
            NObjectElement vobj;
            if (item.asPair().isPresent()) {
                NPairElement ee = item.asPair().get();
                h.name = ee.key().toString();
                if (ee.value().asObject().isPresent()) {
                    vobj = ee.value().asObject().get();
                } else if (ee.value().isNull()) {
                    vobj = NElement.ofObject();
                } else {
                    throw new NIllegalArgumentException(NMsg.ofC("expected pair of string:object fo parameters content"));
                }
            } else if (item.asObject().isPresent()) {
                NObjectElement ee = item.asObject().get();
                h.name = ee.name().orNull();
                h.name = ee.getStringValue("name").orElse(h.name);
                vobj = ee;
            } else {
                throw new NIllegalArgumentException(NMsg.ofC("expected pair or object fo parameters content"));
            }
            h.in = vobj.getStringValue("in").orNull();
            h.deprecated = vobj.getBooleanValue("deprecated").orElse(false);
            h.required = vobj.getBooleanValue("required").orElse(false);
            h.typeName = vobj.getStringValue("type")
                    .orElseGetOptionalFrom(() ->
                            vobj.getObject("schema")
                                    .orElse(NObjectElement.ofEmpty())
                                    .getStringValue("type")
                    )
                    .orElse("");
            h.description = vobj.getStringValue("description").orElse("");
            NElement example = vobj.get("example").orNull();
            if (example != null) {
                h.examples.add(new MExample(null, example));
            }
            h.smartTypeName = getSmartTypeName(vobj);
            NObjectElement schemaObj = vobj.getObject("schema").orNull();
            h.schema = new OpenApiParser().parseOneType(schemaObj == null ? vobj : schemaObj, null, allTypes);
            if (url != null) {
                String refType = h.schema != null && h.schema.getRef() != null
                        ? h.schema.getRef() : h.typeName;
                typeCrossRefs.add(new TypeCrossRef(
                        refType, method, url, paramType
                ));
            }
            all.add(h);
        }
        return all;
    }

    private String getSmartTypeName(NObjectElement obj) {
        String e = _StringUtils.nvl(obj.getStringValue("type").orNull(), "string");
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

    private NObjectElement _root(NElement apiElement) {
        return apiElement.asObject().get();
    }


    public List<MSecurityScheme> findSecuritySchemes(NElement apiElement) {
        NObjectElement components = _root(apiElement).getObject("components").orElse(NObjectElement.ofEmpty());
        NObjectElement securitySchemes = components.getObject("securitySchemes").orElse(NObjectElement.ofEmpty());
        List<MSecurityScheme> all = new ArrayList<>();
        for (NElement item : securitySchemes) {
            NPairElement ee = item.asPair().get();
            NObjectElement eev = ee.value().asObject().get();
            String type = eev.getStringValue("type").orElse("");
            MSecurityScheme r = new MSecurityScheme();
            r.typeName = type;
            r.id = ee.key().toString();
            r.name = eev.getStringValue("name").orElse("");
            r.description = eev.getStringValue("description").orElse("");
            r.in = eev.getStringValue("in").orElse("");
            r.openIdConnectUrl = eev.getStringValue("openIdConnectUrl").orElse("");
            r.scheme = eev.getStringValue("scheme").orElse("");
            r.bearerFormat = eev.getStringValue("bearerFormat").orElse("");
            switch (type) {
                case "apiKey": {
                    r.type = MSecurityScheme.Type.apiKey;
                    break;
                }
                case "http": {
                    r.type = MSecurityScheme.Type.http;
                    break;
                }
                case "oauth2": {
                    r.type = MSecurityScheme.Type.oauth2;
                    break;
                }
                case "openIdConnect": {
                    r.type = MSecurityScheme.Type.openIdConnect;
                    break;
                }
                default: {
                    r.type = MSecurityScheme.Type.other;
                }
            }
            all.add(r);
        }
        return all;
    }


    public Map<String, String> findTagDescriptions(NElement apiElement) {
        Map<String, String> all = new LinkedHashMap<>();
        NArrayElement tags = _root(apiElement).getArray("tags").orElse(null);
        if (tags != null) {
            for (NElement item : tags) {
                NObjectElement o = item.asObject().orNull();
                if (o == null) {
                    continue;
                }
                String name = o.getStringValue("name").orNull();
                if (!NBlankable.isBlank(name)) {
                    all.put(name, o.getStringValue("description").orElse(""));
                }
            }
        }
        return all;
    }

    public List<MServer> findServers(NElement apiElement) {
        List<MServer> all = new ArrayList<>();
        for (NElement srv : _root(apiElement).getArray("servers").orElse(NElement.ofArray())) {
            MServer r = new MServer();
            NObjectElement srvObj = (NObjectElement) srv.asObject().orElse(NElement.ofObject());

            r.url = srvObj.getStringValue("url").orNull();
            r.description = srvObj.getStringValue("description").orNull();
            r.variables = new ArrayList<>();

            NElement vars = srvObj.get("variables").orNull();
            if (vars != null && !vars.isEmpty()) {
                for (NElement item : vars.asObject().get()) {
                    NPairElement v = item.asPair().get();
                    MVar cv = new MVar();
                    cv.id = v.key().asStringValue().get();
                    cv.name = v.key().asStringValue().get();
                    cv.value = v.value().asObject().get().getStringValue("default").orElse("");
                    cv.description = v.value().asObject().get().getStringValue("description").orNull();
                    r.variables.add(cv);
                }
            }
            all.add(r);
        }
        return all;

    }


    public Map<String, TypeInfo> findTypesMap(NElement apiElement) {
        return new OpenApiParser().parseTypes(_root(apiElement));
    }


    public List<MPath> findPaths(NElement apiElement, List<TypeCrossRef> typeCrossRefs) {
        NObjectElement paths = _root(apiElement).get("paths").orElse(NElement.ofObject()).asObject().get();
        return paths.stream().map(x -> {
            NPairElement pair = (NPairElement) x.asPair().get();
            MPath p = new MPath();
            p.url = pair.key().asStringValue().get();
            NArrayElement dparameters = null;
            for (NElement sub : pair.value().asObject().get()) {
                NPairElement v = sub.asPair().get();
                switch (v.key().asStringValue().get()) {
                    case "enabled": {
                        p.enabled = v.value().asStringValue().orElse(null);
                        break;
                    }
                    case "summary": {
                        p.summary = v.value().asStringValue().orElse(null);
                        break;
                    }
                    case "description": {
                        p.description = v.value().asStringValue().orElse(null);
                        break;
                    }
                    case "parameters": {
                        dparameters = v.value().asArray().get();
                        break;
                    }
                    case "deprecated": {
                        p.deprecated = v.value().asBooleanValue().orElse(false);
                        break;
                    }
                }
            }
            p.calls = new ArrayList<>();
            for (NElement sub : pair.value().asObject().get()) {
                NPairElement v = sub.asPair().get();
                switch (NStringUtils.strip(v.key().asStringValue().get()).toLowerCase()) {
                    case "enabled":
                    case "summary":
                    case "description":
                    case "parameters":
                    case "deprecated": {
                        break;
                    }
                    case "post":
                    case "get":
                    case "put":
                    case "patch":
                    case "head":
                    case "options":
                    case "trace":
                    case "connect":
                    case "delete": {
                        MCall call = _fillApiPathMethod(
                                v.value().asObject().orElse(NElement.ofObject()),
                                v.key().asStringValue().get(),
                                p.url,
                                dparameters,
                                apiElement,
                                typeCrossRefs
                        );
                        if (call.enabled == null) {
                            call.enabled = p.enabled;
                        }
                        if (!call.deprecated && p.deprecated) {
                            call.deprecated = true;
                        }
                        p.calls.add(call);
                        break;
                    }
                    default: {
                        throw new NIllegalArgumentException(NMsg.ofC("unsupported method '%s' in %s", v.key().asStringValue().get(), p.url));
                    }
                }
            }
            return p;
        }).collect(Collectors.toList());
    }

    MCall _fillApiPathMethod(NObjectElement call, String method, String url,
                             NArrayElement dparameters, NElement apiElement, List<TypeCrossRef> typeCrossRefs) {
        Map<String, TypeInfo> allTypes = findTypesMap(apiElement);
        NObjectElement schemas = _root(apiElement).getObjectByPath("components", "schemas").orNull();
        MCall cc = new MCall();
        cc.method = method;
        cc.summary = call.getStringValue("summary").orNull();
        cc.description = call.getStringValue("description").orNull();
        NArrayElement tags = call.getArray("tags").orNull();
        if (tags != null) {
            for (NElement tag : tags) {
                String t = tag.asStringValue().orNull();
                if (!NBlankable.isBlank(t)) {
                    cc.tags.add(t);
                }
            }
        }
        cc.enabled = call.getStringValue("enabled").orNull();
        cc.deprecated = call.getBooleanValue("deprecated").orElse(false);
        NArrayElement parameters = call.getArray("parameters")
                .orElseGet(() -> NArrayElementBuilder.of().build());

        cc.headerParameters = new ArrayList<>();
        cc.queryParameters = new ArrayList<>();
        cc.pathParameters = new ArrayList<>();

        if (dparameters != null) {
            cc.headerParameters.addAll(_parseParamList(dparameters.stream().filter(x -> "header".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Header Parameter", typeCrossRefs));
            cc.queryParameters.addAll(_parseParamList(dparameters.stream().filter(x -> "query".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Query Parameter", typeCrossRefs));
            cc.pathParameters.addAll(_parseParamList(dparameters.stream().filter(x -> "path".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Path Parameter", typeCrossRefs));
        }

        cc.headerParameters.addAll(_parseParamList(parameters.stream().filter(x -> "header".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Header Parameter", typeCrossRefs));
        cc.queryParameters.addAll(_parseParamList(parameters.stream().filter(x -> "query".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Query Parameter", typeCrossRefs));
        cc.pathParameters.addAll(_parseParamList(parameters.stream().filter(x -> "path".equals(x.asObject().get().getStringValue("in").orNull())).collect(Collectors.toList()), allTypes, method, url, "Path Parameter", typeCrossRefs));

        NObjectElement requestBody = call.getObject("requestBody").orNull();
        if (requestBody != null && !requestBody.isEmpty()) {
            cc.requestBody = new MCall.RequestBody();
            NObjectElement r = requestBody.getObject("content").orElseGet(() -> NObjectElement.ofEmpty());
            cc.requestBody.required = requestBody.getBooleanValue("required").orElse(false);
            cc.requestBody.description = requestBody.getStringValue("description").orElse("");
            cc.requestBody.contents = new ArrayList<>();
            for (NElement item : r) {
                NPairElement ii = item.asPair().get();
                MCall.Content vv = new MCall.Content();
                vv.setContentType(ii.key().asStringValue().get());
                NObjectElement iiv = ii.value().asObject().get();
                TypeInfo o = new OpenApiParser().parseOneType(iiv, null, allTypes);
                String description = iiv.getStringValue("description").orNull();
                NElement example = iiv.get("example").orNull();
                vv.type = o;
                if (o != null && o.getRef() != null) {
                    typeCrossRefs.add(new TypeCrossRef(
                            o.getRef(), method, url, "Request Body"
                    ));
                }
                cc.requestBody.contents.add(vv);
                if (o!=null && o.getRef() != null) {
                    NElement s = schemas.get(o.getRef()).orNull();
                    if (example == null && s != null) {
                        example = s.asObject().get().get("example").orNull();
                    }
                    if (description == null && s != null) {
                        description = s.asObject().get().getStringValue("description").orNull();
                    }
                }
                if (example != null) {
                    vv.examples.add(new MExample(null, example));
                }
                vv.description = description;
            }
        }
        cc.responses = new ArrayList<>();
        NObjectElement responses = call.getObject("responses").orNull();
        if (responses == null) {
            throw new NIllegalArgumentException(NMsg.ofC("Missing 'responses' element in %s", call));
        }
        responses.stream()
                .forEach(item -> {
                    NPairElement x = item.asPair().get();
                    NElement s = x.key();
                    NElement v = x.value();
                    MCall.Response response = new MCall.Response();
                    cc.responses.add(response);
                    response.code = s.toString();
                    NObjectElement resolvedResponse = resolveResponseValue(v, apiElement);
                    response.description = resolvedResponse.getStringValue("description").orElse("");
                    response.contents = new ArrayList<>();
                    for (NElement icontent : resolvedResponse.getObject("content").orElse(NObjectElement.ofEmpty())) {
                        NPairElement content = icontent.asPair().get();
                        TypeInfo o = new OpenApiParser().parseOneType(content.value().asObject().get(), null, allTypes);
                        MCall.Content respContent = new MCall.Content();
                        response.contents.add(respContent);
                        if (o!=null && o.getUserType()!=null && o.getUserType().equals("$ref")) {
                            typeCrossRefs.add(new TypeCrossRef(
                                    o.getRef(), method,
                                    url, "Response (" + s + ")"
                            ));
                            respContent.setContentType(content.key().asStringValue().get());
                            respContent.type = o;
                            respContent.typeName = o.getRef();
                            respContent.examples.addAll(o.getExamples());
                        }else if(o!=null){
                            respContent.setContentType(content.key().asStringValue().get());
                            respContent.type = o;
                            respContent.typeName = o.getRef();
                            respContent.examples.addAll(o.getExamples());
                        }
                    }
                });
        return cc;
    }

    /**
     * Resolves an operation response that is a {@code $ref} to a component response
     * ({@code #/components/responses/<Name>}) to the referenced response object, so that its
     * description, content and examples are reported instead of being lost. Responses that are
     * already inline are returned unchanged.
     */
    private NObjectElement resolveResponseValue(NElement value, NElement apiElement) {
        NObjectElement v = value == null ? null : value.asObject().orNull();
        if (v == null) {
            return NObjectElement.ofEmpty();
        }
        String ref = v.getStringValue("$ref").orNull();
        if (ref != null && ref.startsWith("#/components/responses/")) {
            String name = ref.substring("#/components/responses/".length());
            NObjectElement components = _root(apiElement).getObject("components").orElse(NObjectElement.ofEmpty());
            NObjectElement globalResponses = components.getObject("responses").orElse(NObjectElement.ofEmpty());
            NElement referenced = globalResponses.get(name).orNull();
            if (referenced != null && referenced.asObject().isPresent()) {
                return referenced.asObject().get();
            }
        }
        return v;
    }
}
