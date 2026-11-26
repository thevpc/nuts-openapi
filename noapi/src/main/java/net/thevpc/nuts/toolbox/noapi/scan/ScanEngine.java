package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.type.Type;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NObjectElement;
import net.thevpc.nuts.elem.NObjectElementBuilder;
import net.thevpc.nuts.io.NPath;

import java.util.*;

/**
 * Scans Spring MVC controllers and DTOs from Java sources and emits an OpenAPI 3 tree that the
 * existing NoAPI pipeline can render. Swagger 2, OpenAPI 3 and protos annotations are read as
 * enrichment; the scanner also works on a plain Spring application with none of them.
 */
public class ScanEngine {

    private static final Set<String> MAPPING_ANNOTATIONS = new LinkedHashSet<>(Arrays.asList(
            "GetMapping", "PostMapping", "PutMapping", "DeleteMapping", "PatchMapping", "RequestMapping"
    ));

    private static final Map<String, String> REASONS = new HashMap<>();

    static {
        REASONS.put("200", "OK");
        REASONS.put("201", "Created");
        REASONS.put("202", "Accepted");
        REASONS.put("204", "No Content");
        REASONS.put("400", "Bad Request");
        REASONS.put("401", "Unauthorized");
        REASONS.put("403", "Forbidden");
        REASONS.put("404", "Not Found");
        REASONS.put("409", "Conflict");
        REASONS.put("422", "Unprocessable Entity");
        REASONS.put("500", "Internal Server Error");
    }

    private final ScanConfig config;
    private final ScanDiagnostics diagnostics;
    private final DocResolver docs = new DocResolver();
    private final SourceIndex index;
    private final DtoSchemaBuilder schemas;
    private final ScanFilters filters;
    private final KodorSidecar sidecar;
    private final ClassFileIndex classFileIndex;
    private final ServiceDocIndex serviceDocIndex;
    private final LinkedHashMap<String, LinkedHashMap<String, NElement>> paths = new LinkedHashMap<>();
    private final LinkedHashMap<String, String> tags = new LinkedHashMap<>();
    private final Set<String> operationIds = new LinkedHashSet<>();
    private final Map<String, NElement> securitySchemes = new LinkedHashMap<>();
    private final Set<String> usedSecuritySchemes = new LinkedHashSet<>();
    private int operationCount;

    public ScanEngine(ScanConfig config, ScanDiagnostics diagnostics) {
        this.config = config;
        this.diagnostics = diagnostics;
        this.index = new SourceIndex(diagnostics);
        this.schemas = new DtoSchemaBuilder(index, diagnostics, docs);
        this.filters = config.filters();
        this.sidecar = new KodorSidecar(diagnostics);
        this.classFileIndex = new ClassFileIndex(diagnostics);
        this.serviceDocIndex = new ServiceDocIndex(index, classFileIndex, docs, diagnostics);
    }

    public ScanResult scan() {
        ModuleInfo module = detectModule();
        autoAddSchemaSources(module);

        Set<String> mainRoots = new LinkedHashSet<>();
        for (String source : config.sources) {
            NPath p = NPath.of(source).normalize().toAbsolute();
            mainRoots.add(p.toString());
        }
        List<String> allRoots = new ArrayList<>(config.sources);
        allRoots.addAll(config.schemaSources);
        for (String source : allRoots) {
            NPath p = NPath.of(source);
            if (!p.exists()) {
                diagnostics.error(null, "source not found: " + source);
                continue;
            }
            index.addRoot(p);
        }
        classFileIndex.addRoots(allRoots);
        // sidecars may describe controllers even when only a binary jar is available, so they are
        // loaded from the main source roots only; schema sources contribute types, not operations.
        sidecar.load(config.sources);
        if (index.types().isEmpty() && sidecar.operations().isEmpty()) {
            diagnostics.error(null, "no Java sources found in the configured roots");
            return result();
        }
        collectSecuritySchemes();

        for (SourceIndex.SourceType st : index.types()) {
            if (!underRoots(st.file, mainRoots)) {
                continue;
            }
            if (!isController(st)) {
                continue;
            }
            scanController(st);
        }
        // Kodor sidecars can describe operations even when the controller is only available as a
        // binary jar. Emit the operations that no parsed Spring controller consumed.
        for (KodorSidecar.Operation op : sidecar.operations()) {
            if (!sidecar.isUsed(op)) {
                scanSidecarOperation(op);
            }
        }

        NObjectElementBuilder root = ApiBuilder.obj()
                .add("openapi", "3.0.0")
                .add("info", buildInfo(module));

        if (!config.servers.isEmpty()) {
            net.thevpc.nuts.elem.NArrayElementBuilder servers = ApiBuilder.arr();
            for (String s : config.servers) {
                servers.add(ApiBuilder.obj().add("url", s).build());
            }
            root.add("servers", servers.build());
        }
        if (!tags.isEmpty()) {
            net.thevpc.nuts.elem.NArrayElementBuilder ta = ApiBuilder.arr();
            for (Map.Entry<String, String> e : tags.entrySet()) {
                NObjectElementBuilder t = ApiBuilder.obj().add("name", e.getKey());
                if (!ApiBuilder.isBlank(e.getValue())) {
                    t.add("description", e.getValue());
                }
                ta.add(t.build());
            }
            root.add("tags", ta.build());
        }

        NObjectElementBuilder pathsObj = ApiBuilder.obj();
        for (Map.Entry<String, LinkedHashMap<String, NElement>> e : paths.entrySet()) {
            NObjectElementBuilder p = ApiBuilder.obj();
            for (Map.Entry<String, NElement> op : e.getValue().entrySet()) {
                p.add(op.getKey().toLowerCase(), op.getValue());
            }
            pathsObj.add(e.getKey(), p.build());
        }
        root.add("paths", pathsObj.build());

        NObjectElementBuilder components = ApiBuilder.obj();
        components.add("schemas", schemas.schemas().build());
        if (!usedSecuritySchemes.isEmpty() || !securitySchemes.isEmpty()) {
            NObjectElementBuilder ss = ApiBuilder.obj();
            for (Map.Entry<String, NElement> e : securitySchemes.entrySet()) {
                ss.add(e.getKey(), e.getValue());
            }
            for (String scheme : usedSecuritySchemes) {
                if (!securitySchemes.containsKey(scheme)) {
                    ss.add(scheme, bearerScheme());
                }
            }
            components.add("securitySchemes", ss.build());
        }
        root.add("components", components.build());

        NObjectElementBuilder custom = ApiBuilder.obj();
        custom.add("openapi-document-id", ApiBuilder.firstNonBlank(config.documentId, slug(ApiBuilder.firstNonBlank(
                config.title, module.title, "api"))));
        root.add("custom", custom.build());

        return result(root.build());
    }

    private ScanResult result() {
        return result(null);
    }

    private ScanResult result(NElement element) {
        return new ScanResult(element, diagnostics, operationCount, schemas.referencedSchemas());
    }

    private NElement buildInfo(ModuleInfo module) {
        String title = ApiBuilder.firstNonBlank(config.title, globalInfo("title"), module.title, "API");
        String version = ApiBuilder.firstNonBlank(config.version, globalInfo("version"), module.version, "1.0.0");
        String description = ApiBuilder.firstNonBlank(config.description, globalInfo("description"), module.description);
        NObjectElementBuilder info = ApiBuilder.obj()
                .add("title", title)
                .add("version", version);
        if (!ApiBuilder.isBlank(description)) {
            info.add("description", description);
        }
        return info.build();
    }

    private Map<String, String> globalInfoCache;

    private String globalInfo(String key) {
        if (globalInfoCache == null) {
            globalInfoCache = new LinkedHashMap<>();
            for (SourceIndex.SourceType st : index.types()) {
                AnnotationExpr def = AnnotationSupport.find(st.declaration,
                        "OpenAPIDefinition", "io.swagger.v3.oas.annotations.OpenAPIDefinition",
                        "SwaggerDefinition", "io.swagger.annotations.SwaggerDefinition");
                if (def != null) {
                    Expression infoExpr = AnnotationSupport.member(def, "info");
                    Map<String, String> m = annotationObject(infoExpr);
                    for (Map.Entry<String, String> e : m.entrySet()) {
                        globalInfoCache.putIfAbsent(e.getKey(), e.getValue());
                    }
                }
                AnnotationExpr info = AnnotationSupport.find(st.declaration,
                        "Info", "io.swagger.v3.oas.annotations.info.Info");
                if (info != null) {
                    for (String k : new String[]{"title", "version", "description"}) {
                        String v = AnnotationSupport.string(info, k, null);
                        if (!ApiBuilder.isBlank(v)) {
                            globalInfoCache.putIfAbsent(k, v);
                        }
                    }
                }
            }
        }
        return globalInfoCache.get(key);
    }

    private Map<String, String> annotationObject(Expression e) {
        Map<String, String> m = new LinkedHashMap<>();
        if (e instanceof NormalAnnotationExpr) {
            NormalAnnotationExpr n = (NormalAnnotationExpr) e;
            for (com.github.javaparser.ast.expr.MemberValuePair p : n.getPairs()) {
                String v = AnnotationSupport.expressionString(p.getValue());
                if (v != null) {
                    m.put(p.getNameAsString(), v);
                }
            }
        }
        return m;
    }

    private boolean isController(SourceIndex.SourceType st) {
        return st.isClass() && AnnotationSupport.has(st.declaration,
                "RestController", "org.springframework.web.bind.annotation.RestController",
                "Controller", "org.springframework.stereotype.Controller");
    }

    private void scanController(SourceIndex.SourceType st) {
        ClassOrInterfaceDeclaration cd = st.asClass();
        if (cd == null) {
            return;
        }
        List<String> classPaths = mappingPaths(AnnotationSupport.find(cd, "RequestMapping",
                "org.springframework.web.bind.annotation.RequestMapping"));
        if (classPaths.isEmpty()) {
            classPaths = Collections.singletonList("");
        }
        ServiceDocIndex.ServiceDoc serviceDoc = serviceDocIndex.resolve(st, cd);
        String explicitClassGroup = classGroup(cd);
        if (explicitClassGroup == null) {
            explicitClassGroup = serviceDoc.group;
        }
        Set<String> classAnnotations = annotationNames(cd);
        String classDoc = docs.typeDoc(cd);
        if (ApiBuilder.isBlank(classDoc)) {
            classDoc = serviceDoc.description;
        }
        boolean classHidden = isHidden(cd) || serviceDoc.hidden;
        boolean classDeprecated = AnnotationSupport.has(cd, "Deprecated", "java.lang.Deprecated")
                || serviceDoc.deprecated;
        boolean classSecure = isSecure(cd);

        for (MethodDeclaration method : cd.getMethods()) {
            AnnotationExpr mapping = findMapping(method);
            if (mapping == null) {
                continue;
            }
            ServiceDocIndex.MethodDoc serviceMethod = serviceDoc.find(method, index);
            if (!config.includeHidden && (classHidden || isHidden(method)
                    || (serviceMethod != null && serviceMethod.hidden))) {
                continue;
            }
            List<String> methodPaths = mappingPaths(mapping);
            if (methodPaths.isEmpty()) {
                methodPaths = Collections.singletonList("");
            }
            List<String> httpMethods = httpMethods(mapping);
            if (httpMethods.isEmpty()) {
                httpMethods = Collections.singletonList("GET");
                diagnostics.warn(st.file, "mapping without HTTP method on " + st.simpleName + "." + method.getNameAsString() + "; assuming GET");
            }
            String methodName = method.getNameAsString();
            Set<String> annotations = new LinkedHashSet<>(classAnnotations);
            annotations.addAll(annotationNames(method));

            String explicitGroup = methodGroup(method);
            if (explicitGroup == null && serviceMethod != null) {
                explicitGroup = serviceMethod.group;
            }
            if (explicitGroup == null) {
                explicitGroup = explicitClassGroup;
            }

            for (String classPath : classPaths) {
                for (String methodPath : methodPaths) {
                    String fullPath = joinPath(classPath, methodPath);
                    String group = filters.groupFor(st.fqn, st.packageName, st.file,
                            methodName, fullPath, annotations, explicitGroup);
                    if (group == null) {
                        group = defaultGroup(st, cd);
                    }
                    if (!filters.matches(st.fqn, st.packageName, st.file, methodName, fullPath, annotations, group)) {
                        continue;
                    }
                    for (String httpMethod : httpMethods) {
                        scanOperation(st, cd, method, mapping, httpMethod, fullPath, group,
                                classDoc, classDeprecated, classSecure, serviceMethod);
                    }
                }
            }
        }
    }

    private void scanOperation(SourceIndex.SourceType st,
                               ClassOrInterfaceDeclaration cd,
                               MethodDeclaration method,
                               AnnotationExpr mapping,
                               String httpMethod,
                               String path,
                               String group,
                               String classDoc,
                               boolean classDeprecated,
                               boolean classSecure,
                               ServiceDocIndex.MethodDoc serviceMethod) {
        operationCount++;
        String methodName = method.getNameAsString();
        String operationId = uniqueOperationId(operationId(method, st.simpleName, methodName));
        String classDotMethod = st.simpleName + "." + methodName;
        String classHashMethod = st.simpleName + "#" + methodName;
        String httpPath = httpMethod + " " + path;
        ScanConfig.OperationOverride ov = config.overrideFor(operationId, classDotMethod, classHashMethod,
                st.fqn + "." + methodName, httpPath, path);
        if (ov != null && Boolean.TRUE.equals(ov.hidden)) {
            operationCount--;
            return;
        }
        KodorSidecar.Operation sc = sidecar.find(st.simpleName, methodName, operationId, httpMethod, path);
        if (sc != null) {
            sidecar.markUsed(sc);
        }
        if (sc != null && !ApiBuilder.isBlank(sc.group)
                && (group == null || group.equals(defaultGroup(st, cd)))) {
            group = sc.group;
        }
        DocResolver.DocInfo doc = docs.methodDoc(method);
        String summary = doc.summary;
        String description = doc.description;
        if (serviceMethod != null) {
            if (!doc.summaryExplicit && !ApiBuilder.isBlank(serviceMethod.summary)) {
                summary = serviceMethod.summary;
                doc.summaryExplicit = true;
            }
            if (!doc.descriptionExplicit && !ApiBuilder.isBlank(serviceMethod.description)) {
                description = serviceMethod.description;
                doc.descriptionExplicit = true;
            }
        }
        if (sc != null && !ApiBuilder.isBlank(sc.summary) && !doc.summaryExplicit) {
            summary = sc.summary;
        }
        if (sc != null && !ApiBuilder.isBlank(sc.description) && !doc.descriptionExplicit) {
            description = sc.description;
        }
        if (ApiBuilder.isBlank(summary)) {
            summary = docs.conventionalSummary(methodName, httpMethod, path);
        }
        if (ApiBuilder.isBlank(description)) {
            description = summary;
        }
        if (ov != null) {
            if (!ApiBuilder.isBlank(ov.summary)) {
                summary = ov.summary;
            }
            if (!ApiBuilder.isBlank(ov.description)) {
                description = ov.description;
            }
            if (!ApiBuilder.isBlank(ov.group)) {
                group = ov.group;
            }
        }
        summary = config.applyText(summary);
        description = config.applyText(description);
        boolean secure = classSecure || isSecure(method)
                || (sc != null && isSidecarSecure(sc.security));
        String consumes = firstConsumes(mapping);
        String produces = firstProduces(mapping);

        NObjectElementBuilder op = ApiBuilder.obj()
                .add("operationId", operationId)
                .add("summary", summary);
        if (!ApiBuilder.isBlank(description)) {
            op.add("description", description);
        }
        if (!ApiBuilder.isBlank(group)) {
            op.add("tags", ApiBuilder.strings(Collections.singletonList(group)).build());
            tags.putIfAbsent(group, config.applyText(classDoc));
        }
        if (classDeprecated || AnnotationSupport.has(method, "Deprecated", "java.lang.Deprecated")
                || (serviceMethod != null && serviceMethod.deprecated)
                || Boolean.TRUE.equals(AnnotationSupport.bool(
                AnnotationSupport.find(method, "Operation", "io.swagger.v3.oas.annotations.Operation"),
                "deprecated", false))) {
            op.add("deprecated", true);
        }

        List<NElement> parameters = new ArrayList<>();
        List<ParamSpec> paramSpecs = new ArrayList<>();
        BodySpec body = null;
        boolean validated = AnnotationSupport.has(cd, "Validated", "org.springframework.validation.annotation.Validated");

        for (Parameter p : method.getParameters()) {
            if (isIgnoredParameter(p)) {
                continue;
            }
            String desc = docs.parameterDoc(p, method);
            int paramIndex = method.getParameters().indexOf(p);
            String serviceExample = serviceMethod == null ? null
                    : serviceMethod.paramExample(p.getNameAsString(), paramIndex);
            boolean explicitParam = doc.params.containsKey(p.getNameAsString());
            if (!explicitParam && serviceMethod != null) {
                String serviceDesc = serviceMethod.paramDescription(p.getNameAsString(),
                        method.getParameters().indexOf(p));
                if (!ApiBuilder.isBlank(serviceDesc)) {
                    desc = serviceDesc;
                    explicitParam = true;
                }
            }
            if (!explicitParam && sc != null) {
                String sidecarDesc = sidecarParamDescription(sc, p);
                if (!ApiBuilder.isBlank(sidecarDesc)) {
                    desc = sidecarDesc;
                }
            }
            desc = config.applyText(desc);
            AnnotationExpr pathVar = AnnotationSupport.find(p, "PathVariable",
                    "org.springframework.web.bind.annotation.PathVariable");
            AnnotationExpr reqParam = AnnotationSupport.find(p, "RequestParam",
                    "org.springframework.web.bind.annotation.RequestParam");
            AnnotationExpr reqHeader = AnnotationSupport.find(p, "RequestHeader",
                    "org.springframework.web.bind.annotation.RequestHeader");
            AnnotationExpr cookie = AnnotationSupport.find(p, "CookieValue",
                    "org.springframework.web.bind.annotation.CookieValue");
            AnnotationExpr reqBody = AnnotationSupport.find(p, "RequestBody",
                    "org.springframework.web.bind.annotation.RequestBody");
            AnnotationExpr reqPart = AnnotationSupport.find(p, "RequestPart",
                    "org.springframework.web.bind.annotation.RequestPart");
            AnnotationExpr modelAttr = AnnotationSupport.find(p, "ModelAttribute",
                    "org.springframework.web.bind.annotation.ModelAttribute");
            AnnotationExpr valid = AnnotationSupport.find(p, "Valid", "jakarta.validation.Valid",
                    "javax.validation.Valid", "Validated", "org.springframework.validation.annotation.Validated");
            if (valid != null) {
                validated = true;
            }

            if (reqBody != null) {
                BodySpec b = new BodySpec();
                b.type = index.resolveType(p.getType(), st.cu, methodTypeVars(cd, method));
                b.description = config.applyText(desc);
                b.required = !Boolean.FALSE.equals(AnnotationSupport.bool(reqBody, "required", true));
                b.contentType = ApiBuilder.firstNonBlank(consumes, "application/json");
                b.example = exampleOf(p);
                if (b.example == null && serviceExample != null) {
                    b.example = ApiBuilder.str(serviceExample);
                }
                body = b;
                continue;
            }
            if (reqPart != null || isMultipart(p.getType())) {
                if (body == null) {
                    body = new BodySpec();
                    body.type = JavaTypeRef.of("java.lang.Object");
                    body.contentType = "multipart/form-data";
                    body.required = true;
                    body.multipart = true;
                }
                body.multipart = true;
                body.contentType = "multipart/form-data";
                ParamSpec part = new ParamSpec();
                part.name = annotationName(reqPart, p.getNameAsString());
                part.in = "formData";
                part.required = !Boolean.FALSE.equals(AnnotationSupport.bool(reqPart, "required", true));
                part.type = index.resolveType(p.getType(), st.cu, methodTypeVars(cd, method));
                part.description = desc;
                part.example = exampleOf(p);
                if (part.example == null && serviceExample != null) {
                    part.example = ApiBuilder.str(serviceExample);
                }
                paramSpecs.add(part);
                continue;
            }
            if (modelAttr != null) {
                diagnostics.warn(st.file, "ignoring @ModelAttribute parameter " + p.getNameAsString()
                        + " in " + st.simpleName + "." + methodName);
                continue;
            }

            ParamSpec ps = new ParamSpec();
            ps.type = index.resolveType(p.getType(), st.cu, methodTypeVars(cd, method));
            ps.description = desc;
            ps.example = exampleOf(p);
            if (ps.example == null && serviceExample != null) {
                ps.example = ApiBuilder.str(serviceExample);
            }
            if (pathVar != null) {
                ps.in = "path";
                ps.name = annotationName(pathVar, p.getNameAsString());
                ps.required = true;
            } else if (reqParam != null) {
                ps.in = "query";
                ps.name = annotationName(reqParam, p.getNameAsString());
                String defaultValue = AnnotationSupport.string(reqParam, "defaultValue", null);
                ps.defaultValue = defaultValue;
                ps.required = !Boolean.FALSE.equals(AnnotationSupport.bool(reqParam, "required", true))
                        && ApiBuilder.isBlank(defaultValue);
            } else if (reqHeader != null) {
                ps.in = "header";
                ps.name = annotationName(reqHeader, p.getNameAsString());
                ps.required = !Boolean.FALSE.equals(AnnotationSupport.bool(reqHeader, "required", true));
            } else if (cookie != null) {
                ps.in = "cookie";
                ps.name = annotationName(cookie, p.getNameAsString());
                ps.required = !Boolean.FALSE.equals(AnnotationSupport.bool(cookie, "required", true));
            } else {
                diagnostics.info(st.file, "ignoring unannotated parameter " + p.getNameAsString()
                        + " in " + st.simpleName + "." + methodName);
                continue;
            }
            paramSpecs.add(ps);
        }

        // path variables declared in the URL but not in the signature
        for (String pv : pathVariables(path)) {
            boolean found = false;
            for (ParamSpec ps : paramSpecs) {
                if ("path".equals(ps.in) && pv.equals(ps.name)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                ParamSpec ps = new ParamSpec();
                ps.name = pv;
                ps.in = "path";
                ps.required = true;
                ps.type = JavaTypeRef.of("java.lang.String");
                ps.description = docs.humanize(pv);
                paramSpecs.add(ps);
            }
        }
        body = collectImplicitParams(method, paramSpecs, body, st.cu);
        body = collectImplicitParams(cd, paramSpecs, body, st.cu);
        applyMethodParameters(method, paramSpecs, st.cu);
        body = applyMethodRequestBody(method, body, st.cu);
        for (ParamSpec ps : paramSpecs) {
            if ("formData".equals(ps.in)) {
                continue; // represented by the multipart request body
            }
            parameters.add(buildParameter(ps, st.cu, methodTypeVars(cd, method)));
        }
        if (!parameters.isEmpty()) {
            op.add("parameters", ApiBuilder.elements(parameters).build());
        }

        if (body != null) {
            op.add("requestBody", buildRequestBody(body, st, cd, method));
        }

        Map<String, String> explicit = explicitResponses(method);
        if (explicit.isEmpty()) {
            explicit = explicitResponses(cd);
        }
        String responseDescription = doc.returnDescription;
        if (ApiBuilder.isBlank(responseDescription) && serviceMethod != null) {
            responseDescription = serviceMethod.returnDescription;
        }
        op.add("responses", buildResponses(st, cd, method, httpMethod, produces, secure, validated, explicit,
                sc == null ? null : sc.status, responseDescription));

        if (secure) {
            List<String> names = explicitSecurity(method);
            if (names.isEmpty()) {
                names = explicitSecurity(cd);
            }
            if (names.isEmpty()) {
                names = Collections.singletonList(config.securityScheme);
            }
            net.thevpc.nuts.elem.NArrayElementBuilder sec = ApiBuilder.arr();
            for (String scheme : names) {
                usedSecuritySchemes.add(scheme);
                sec.add(ApiBuilder.obj().add(scheme, ApiBuilder.arr().build()).build());
            }
            op.add("security", sec.build());
        }

        NObjectElementBuilder source = ApiBuilder.obj()
                .add("class", st.fqn)
                .add("method", methodName)
                .add("file", st.file);
        method.getBegin().ifPresent(pos -> source.add("line", pos.line));
        if (!ApiBuilder.isBlank(group)) {
            source.add("group", group);
        }
        if (sc != null) {
            source.add("sidecar", true);
            if (!ApiBuilder.isBlank(sc.sourceFile)) {
                source.add("sidecar-file", sc.sourceFile);
            }
        }
        op.add("x-source", source.build());

        LinkedHashMap<String, NElement> ops = paths.computeIfAbsent(path, k -> new LinkedHashMap<>());
        String verbKey = httpMethod.toLowerCase();
        if (ops.containsKey(verbKey)) {
            diagnostics.warn(st.file, "duplicate mapping " + httpMethod + " " + path
                    + " in " + st.simpleName + "." + methodName + "; keeping the first one");
        } else {
            ops.put(verbKey, op.build());
        }
    }

    private String uniqueOperationId(String operationId) {
        String id = operationId;
        int i = 2;
        while (!operationIds.add(id)) {
            id = operationId + "_" + i++;
        }
        return id;
    }

    private void applyMethodParameters(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node,
                                       List<ParamSpec> params, CompilationUnit cu) {
        if (node == null) {
            return;
        }
        List<AnnotationExpr> all = new ArrayList<>();
        for (AnnotationExpr a : AnnotationSupport.findAll(node, "Parameter",
                "io.swagger.v3.oas.annotations.Parameter")) {
            all.add(a);
        }
        for (AnnotationExpr many : AnnotationSupport.findAll(node, "Parameters",
                "io.swagger.v3.oas.annotations.Parameters")) {
            Expression e = AnnotationSupport.member(many, "value");
            collectAnnotations(e, all);
        }
        for (AnnotationExpr a : all) {
            String name = AnnotationSupport.string(a, "name", null);
            String in = AnnotationSupport.string(a, "in", null);
            Boolean hidden = AnnotationSupport.bool(a, "hidden", false);
            if (ApiBuilder.isBlank(name)) {
                continue;
            }
            ParamSpec found = null;
            for (ParamSpec p : params) {
                if (name.equals(p.name) && (in == null || in.equalsIgnoreCase(p.in))) {
                    found = p;
                    break;
                }
            }
            if (Boolean.TRUE.equals(hidden)) {
                if (found != null) {
                    params.remove(found);
                }
                continue;
            }
            if (found == null) {
                found = new ParamSpec();
                found.name = name;
                found.in = in == null ? "query" : in;
                found.type = parameterSchemaType(a, cu);
                params.add(found);
            }
            String desc = AnnotationSupport.string(a, "description", null);
            if (!ApiBuilder.isBlank(desc)) {
                found.description = desc;
            }
            Boolean req = AnnotationSupport.bool(a, "required", null);
            if (req != null) {
                found.required = req;
            }
            Expression ex = AnnotationSupport.member(a, "example");
            if (ex != null) {
                found.example = ApiBuilder.str(AnnotationSupport.expressionString(ex));
            }
        }
    }

    private BodySpec applyMethodRequestBody(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> method,
                                            BodySpec body, CompilationUnit cu) {
        AnnotationExpr rb = AnnotationSupport.find(method, "RequestBody",
                "io.swagger.v3.oas.annotations.parameters.RequestBody");
        if (rb == null) {
            return body;
        }
        if (body == null) {
            body = new BodySpec();
            body.type = JavaTypeRef.of("java.lang.Object");
            body.contentType = "application/json";
            body.required = !Boolean.FALSE.equals(AnnotationSupport.bool(rb, "required", false));
            body.description = AnnotationSupport.string(rb, "description", null);
            Expression content = AnnotationSupport.member(rb, "content");
            AnnotationExpr contentAnn = asAnnotation(content);
            if (contentAnn != null) {
                AnnotationExpr schema = asAnnotation(AnnotationSupport.member(contentAnn, "schema"));
                if (schema != null) {
                    List<String> impl = AnnotationSupport.classNames(schema, "implementation");
                    if (!impl.isEmpty()) {
                        body.type = JavaTypeRef.of(index.resolveName(impl.get(0), cu));
                    }
                }
            } else {
                AnnotationExpr schema = asAnnotation(AnnotationSupport.member(rb, "schema"));
                if (schema != null) {
                    List<String> impl = AnnotationSupport.classNames(schema, "implementation");
                    if (!impl.isEmpty()) {
                        body.type = JavaTypeRef.of(index.resolveName(impl.get(0), cu));
                    }
                }
            }
        } else {
            String desc = AnnotationSupport.string(rb, "description", null);
            if (!ApiBuilder.isBlank(desc)) {
                body.description = desc;
            }
            Boolean req = AnnotationSupport.bool(rb, "required", null);
            if (req != null) {
                body.required = req;
            }
        }
        return body;
    }

    private AnnotationExpr asAnnotation(Expression e) {
        return e instanceof AnnotationExpr ? (AnnotationExpr) e : null;
    }

    private JavaTypeRef parameterSchemaType(AnnotationExpr a, CompilationUnit cu) {
        AnnotationExpr schema = asAnnotation(AnnotationSupport.member(a, "schema"));
        if (schema != null) {
            List<String> impl = AnnotationSupport.classNames(schema, "implementation");
            if (!impl.isEmpty()) {
                return JavaTypeRef.of(index.resolveName(impl.get(0), cu));
            }
            String type = AnnotationSupport.string(schema, "type", null);
            if (!ApiBuilder.isBlank(type)) {
                return typeFromName(type, cu);
            }
        }
        return JavaTypeRef.of("java.lang.String");
    }

    private void collectAnnotations(Expression e, List<AnnotationExpr> out) {
        if (e == null) {
            return;
        }
        if (e instanceof com.github.javaparser.ast.expr.ArrayInitializerExpr) {
            for (Expression item : ((com.github.javaparser.ast.expr.ArrayInitializerExpr) e).getValues()) {
                collectAnnotations(item, out);
            }
        } else if (e instanceof AnnotationExpr) {
            out.add((AnnotationExpr) e);
        }
    }

    private void scanSidecarOperation(KodorSidecar.Operation sc) {
        if (sc == null || ApiBuilder.isBlank(sc.path)) {
            if (sc != null) {
                diagnostics.warn(sc.sourceFile, "Kodor sidecar operation without a path was ignored");
            }
            return;
        }
        String path = sc.path.startsWith("/") ? sc.path : "/" + sc.path;
        String httpMethod = ApiBuilder.firstNonBlank(sc.httpMethod, "GET").toUpperCase();
        String methodName = ApiBuilder.firstNonBlank(sc.javaMethod, "operation");
        String operationId = uniqueOperationId(ApiBuilder.firstNonBlank(sc.operationId,
                ApiBuilder.firstNonBlank(sc.className, "Kodor") + "." + methodName));
        String httpPath = httpMethod + " " + path;
        ScanConfig.OperationOverride ov = config.overrideFor(operationId,
                (sc.className == null ? "Kodor" : sc.className) + "." + methodName,
                (sc.className == null ? "Kodor" : sc.className) + "#" + methodName, httpPath, path);
        if (ov != null && Boolean.TRUE.equals(ov.hidden)) {
            return;
        }
        operationCount++;
        String summary = ApiBuilder.firstNonBlank(sc.summary, docs.conventionalSummary(methodName, httpMethod, path));
        String description = ApiBuilder.firstNonBlank(sc.description, summary);
        String group = sc.group;
        if (ov != null) {
            if (!ApiBuilder.isBlank(ov.summary)) {
                summary = ov.summary;
            }
            if (!ApiBuilder.isBlank(ov.description)) {
                description = ov.description;
            }
            if (!ApiBuilder.isBlank(ov.group)) {
                group = ov.group;
            }
        }
        summary = config.applyText(summary);
        description = config.applyText(description);
        if (ApiBuilder.isBlank(group)) {
            group = docs.humanize(ApiBuilder.firstNonBlank(sc.className, "Kodor"));
        }
        NObjectElementBuilder op = ApiBuilder.obj()
                .add("operationId", operationId)
                .add("summary", summary);
        if (!ApiBuilder.isBlank(description)) {
            op.add("description", description);
        }
        if (!ApiBuilder.isBlank(group)) {
            op.add("tags", ApiBuilder.strings(Collections.singletonList(group)).build());
            tags.putIfAbsent(group, null);
        }

        List<NElement> parameters = new ArrayList<>();
        BodySpec body = null;
        for (KodorSidecar.Param sp : sc.params.values()) {
            if ("body".equalsIgnoreCase(sp.in)) {
                body = new BodySpec();
                body.type = typeFromName(sp.type, null);
                body.description = sp.description;
                body.required = sp.required == null || sp.required;
                body.contentType = "application/json";
                continue;
            }
            if ("formdata".equalsIgnoreCase(sp.in)) {
                continue;
            }
            ParamSpec ps = new ParamSpec();
            ps.name = sp.name;
            ps.in = ApiBuilder.firstNonBlank(sp.in, "query").toLowerCase();
            ps.description = sp.description;
            ps.required = sp.required != null && sp.required;
            ps.type = typeFromName(sp.type, null);
            parameters.add(buildParameter(ps, null, null));
        }
        if (body == null && !ApiBuilder.isBlank(sc.requestBody)) {
            body = new BodySpec();
            body.type = typeFromName(sc.requestBody, null);
            body.required = true;
            body.contentType = "application/json";
        }
        if (!parameters.isEmpty()) {
            op.add("parameters", ApiBuilder.elements(parameters).build());
        }
        if (body != null) {
            NObjectElementBuilder b = ApiBuilder.obj().add("required", body.required);
            if (!ApiBuilder.isBlank(body.description)) {
                b.add("description", body.description);
            }
            b.add("content", ApiBuilder.obj().add(body.contentType,
                    ApiBuilder.obj().add("schema", schemas.schema(body.type, null, null, "sidecar body")).build()).build());
            op.add("requestBody", b.build());
        }

        boolean secure = !ApiBuilder.isBlank(sc.security) && !"none".equalsIgnoreCase(sc.security)
                && !"false".equalsIgnoreCase(sc.security) && !"public".equalsIgnoreCase(sc.security);
        String code = sc.status == null ? statusFromKind(sc.kind) : String.valueOf(sc.status);
        NObjectElementBuilder responses = ApiBuilder.obj();
        NObjectElementBuilder response = ApiBuilder.obj()
                .add("description", REASONS.getOrDefault(code, "Response"));
        if (!"204".equals(code) && !ApiBuilder.isBlank(sc.response)) {
            JavaTypeRef rt = typeFromName(sc.response, null);
            response.add("content", ApiBuilder.obj()
                    .add("application/json", ApiBuilder.obj()
                            .add("schema", schemas.schema(rt, null, null, "sidecar response")).build())
                    .build());
        }
        responses.add(code, response.build());
        if (secure) {
            responses.add("401", ApiBuilder.obj().add("description", "Unauthorized").build());
            responses.add("403", ApiBuilder.obj().add("description", "Forbidden").build());
        }
        if ("FOUND_OPTIONAL".equalsIgnoreCase(sc.kind)) {
            responses.add("404", ApiBuilder.obj().add("description", "Not Found").build());
        }
        op.add("responses", responses.build());

        if (secure) {
            String scheme = isSidecarSecure(sc.security) ? config.securityScheme : sc.security;
            usedSecuritySchemes.add(scheme);
            op.add("security", ApiBuilder.arr().add(
                    ApiBuilder.obj().add(scheme, ApiBuilder.arr().build()).build()).build());
        }
        NObjectElementBuilder source = ApiBuilder.obj()
                .add("sidecar", true)
                .add("method", methodName);
        if (!ApiBuilder.isBlank(sc.className)) {
            source.add("class", sc.className);
        }
        if (!ApiBuilder.isBlank(sc.sourceFile)) {
            source.add("file", sc.sourceFile);
        }
        if (!ApiBuilder.isBlank(group)) {
            source.add("group", group);
        }
        op.add("x-source", source.build());

        LinkedHashMap<String, NElement> ops = paths.computeIfAbsent(path, k -> new LinkedHashMap<>());
        String verbKey = httpMethod.toLowerCase();
        if (ops.containsKey(verbKey)) {
            diagnostics.warn(sc.sourceFile, "duplicate sidecar mapping " + httpMethod + " " + path + "; keeping the first one");
        } else {
            ops.put(verbKey, op.build());
        }
    }

    private String statusFromKind(String kind) {
        if (kind == null) {
            return "200";
        }
        switch (kind.toUpperCase()) {
            case "CREATED":
            case "CREATED_DTO":
                return "201";
            case "DELETED":
                return "200";
            case "VOID":
                return "204";
            default:
                return "200";
        }
    }

    private BodySpec collectImplicitParams(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node,
                                           List<ParamSpec> params, BodySpec body, CompilationUnit cu) {
        if (node == null) {
            return body;
        }
        List<AnnotationExpr> all = new ArrayList<>();
        AnnotationExpr one = AnnotationSupport.find(node, "ApiImplicitParam", "io.swagger.annotations.ApiImplicitParam");
        if (one != null) {
            all.add(one);
        }
        AnnotationExpr many = AnnotationSupport.find(node, "ApiImplicitParams", "io.swagger.annotations.ApiImplicitParams");
        if (many != null) {
            Expression e = AnnotationSupport.member(many, "value");
            if (e instanceof com.github.javaparser.ast.expr.ArrayInitializerExpr) {
                for (Expression item : ((com.github.javaparser.ast.expr.ArrayInitializerExpr) e).getValues()) {
                    if (item instanceof AnnotationExpr) {
                        all.add((AnnotationExpr) item);
                    }
                }
            } else if (e instanceof AnnotationExpr) {
                all.add((AnnotationExpr) e);
            }
        }
        for (AnnotationExpr a : all) {
            String name = AnnotationSupport.string(a, "name", null);
            if (ApiBuilder.isBlank(name)) {
                continue;
            }
            String in = AnnotationSupport.string(a, "paramType", "query");
            if ("body".equalsIgnoreCase(in)) {
                if (body == null) {
                    body = new BodySpec();
                    body.type = typeFromName(AnnotationSupport.string(a, "dataType", "object"), cu);
                    body.required = !Boolean.FALSE.equals(AnnotationSupport.bool(a, "required", false));
                    body.description = AnnotationSupport.string(a, "value", null);
                    body.contentType = "application/json";
                }
                continue;
            }
            boolean exists = false;
            for (ParamSpec p : params) {
                if (name.equals(p.name) && in.equals(p.in)) {
                    exists = true;
                    break;
                }
            }
            if (exists) {
                continue;
            }
            ParamSpec ps = new ParamSpec();
            ps.name = name;
            ps.in = "form".equalsIgnoreCase(in) ? "formData" : in.toLowerCase();
            ps.description = AnnotationSupport.string(a, "value", null);
            ps.required = !Boolean.FALSE.equals(AnnotationSupport.bool(a, "required", false));
            ps.type = typeFromName(AnnotationSupport.string(a, "dataType", "object"), cu);
            ps.defaultValue = AnnotationSupport.string(a, "defaultValue", null);
            String example = AnnotationSupport.string(a, "example", null);
            if (!ApiBuilder.isBlank(example)) {
                ps.example = ApiBuilder.str(example);
            }
            params.add(ps);
        }
        return body;
    }

    private JavaTypeRef typeFromName(String name, CompilationUnit cu) {
        if (name == null) {
            return JavaTypeRef.of("java.lang.Object");
        }
        String n = name.trim();
        if (n.endsWith("[]")) {
            JavaTypeRef base = typeFromName(n.substring(0, n.length() - 2), cu);
            JavaTypeRef arr = SourceIndex.copy(base);
            arr.array = true;
            arr.arrayDimensions++;
            return arr;
        }
        switch (n.toLowerCase()) {
            case "string":
                return JavaTypeRef.of("java.lang.String");
            case "int":
            case "integer":
                return JavaTypeRef.of("java.lang.Integer");
            case "long":
                return JavaTypeRef.of("java.lang.Long");
            case "float":
                return JavaTypeRef.of("java.lang.Float");
            case "double":
                return JavaTypeRef.of("java.lang.Double");
            case "boolean":
                return JavaTypeRef.of("java.lang.Boolean");
            case "date":
                return JavaTypeRef.of("java.time.LocalDate");
            case "date-time":
            case "datetime":
                return JavaTypeRef.of("java.time.Instant");
            case "object":
                return JavaTypeRef.of("java.lang.Object");
            default:
                return JavaTypeRef.of(n.indexOf('.') >= 0 || cu == null ? n : index.resolveName(n, cu));
        }
    }

    private NElement buildRequestBody(BodySpec body, SourceIndex.SourceType st,
                                      ClassOrInterfaceDeclaration cd, MethodDeclaration method) {
        NObjectElementBuilder b = ApiBuilder.obj();
        b.add("required", body.required);
        if (!ApiBuilder.isBlank(body.description)) {
            b.add("description", body.description);
        }
        if (body.multipart) {
            // parts are described as parameters in formData; expose the object shape as well
            NObjectElementBuilder props = ApiBuilder.obj();
            for (Parameter p : method.getParameters()) {
                AnnotationExpr part = AnnotationSupport.find(p, "RequestPart",
                        "org.springframework.web.bind.annotation.RequestPart");
                if (part != null || isMultipart(p.getType())) {
                    NElement s = schemas.schema(index.resolveType(p.getType(), st.cu, methodTypeVars(cd, method)),
                            st.cu, methodTypeVars(cd, method), "multipart");
                    props.add(annotationName(part, p.getNameAsString()), s);
                }
            }
            NElement contentSchema = ApiBuilder.obj()
                    .add("type", "object")
                    .add("properties", props.build())
                    .build();
            b.add("content", ApiBuilder.obj()
                    .add("multipart/form-data", ApiBuilder.obj()
                            .add("schema", contentSchema)
                            .build())
                    .build());
        } else {
            NObjectElementBuilder media = ApiBuilder.obj();
            media.add("schema", schemas.schema(body.type, st.cu, methodTypeVars(cd, method), "request body"));
            if (body.example != null) {
                media.add("example", body.example);
            }
            b.add("content", ApiBuilder.obj().add(body.contentType, media.build()).build());
        }
        return b.build();
    }

    private NElement buildParameter(ParamSpec ps, CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        NObjectElementBuilder p = ApiBuilder.obj()
                .add("name", ps.name)
                .add("in", ps.in)
                .add("required", ps.required);
        if (!ApiBuilder.isBlank(ps.description)) {
            p.add("description", ps.description);
        }
        if (ps.deprecated) {
            p.add("deprecated", true);
        }
        if (ps.defaultValue != null && !ps.defaultValue.isEmpty()) {
            p.add("schema", ApiBuilder.obj()
                    .addAll(schemaObject(schemas.schema(ps.type, cu, typeVars, "parameter " + ps.name)))
                    .add("default", ps.defaultValue)
                    .build());
        } else {
            p.add("schema", schemas.schema(ps.type, cu, typeVars, "parameter " + ps.name));
        }
        if (ps.example != null) {
            p.add("example", ps.example);
        }
        return p.build();
    }

    private NElement buildResponses(SourceIndex.SourceType st, ClassOrInterfaceDeclaration cd,
                                    MethodDeclaration method, String httpMethod, String produces,
                                    boolean classSecure, boolean validated, Map<String, String> explicit,
                                    Integer preferredStatus, String responseDescription) {
        String code = responseCode(method, httpMethod, preferredStatus);
        JavaTypeRef type = responseType(method, st.cu, methodTypeVars(cd, method));
        NObjectElementBuilder responses = ApiBuilder.obj();

        Map<String, String> all = new LinkedHashMap<>();
        if (type != null && !"void".equals(type.fqn)) {
            all.put(code, ApiBuilder.firstNonBlank(responseDescription, "Successful response"));
        } else {
            if ("204".equals(code)) {
                all.put("204", "No Content");
            }
        }
        if (validated) {
            all.putIfAbsent("400", "Bad Request");
        }
        if (classSecure || isSecure(method)) {
            all.putIfAbsent("401", "Unauthorized");
            all.putIfAbsent("403", "Forbidden");
        }
        if (method.toString().contains("foundOptional")
                || method.toString().contains("Optional<")
                || method.toString().contains("NOptional<")) {
            all.putIfAbsent("404", "Not Found");
        }
        for (Map.Entry<String, String> e : explicit.entrySet()) {
            all.put(e.getKey(), e.getValue());
        }
        if (all.isEmpty()) {
            all.put("200", "Successful response");
        }

        for (Map.Entry<String, String> e : all.entrySet()) {
            String respCode = e.getKey();
            NObjectElementBuilder r = ApiBuilder.obj().add("description",
                    ApiBuilder.firstNonBlank(e.getValue(), REASONS.getOrDefault(respCode, "Response")));
            if (respCode.equals(code) && type != null && !"void".equals(type.fqn)
                    && (respCode.startsWith("2") || explicit.containsKey(code))) {
                String contentType = contentTypeFor(type, produces);
                NObjectElementBuilder media = ApiBuilder.obj();
                media.add("schema", schemas.schema(type, st.cu, methodTypeVars(cd, method), "response"));
                r.add("content", ApiBuilder.obj().add(contentType, media.build()).build());
            }
            responses.add(respCode, r.build());
        }
        return responses.build();
    }

    private String contentTypeFor(JavaTypeRef type, String produces) {
        if (type != null && type.isNamed("org.springframework.core.io.Resource", "java.io.InputStream",
                "java.io.OutputStream", "org.springframework.core.io.InputStreamResource")) {
            return "application/octet-stream";
        }
        if (type != null && type.array && type.isNamed("byte")) {
            return "application/octet-stream";
        }
        return ApiBuilder.firstNonBlank(produces, "application/json");
    }

    private JavaTypeRef responseType(MethodDeclaration method, CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        Type t = method.getType();
        JavaTypeRef r = index.resolveType(t, cu, typeVars);
        while (r != null && (r.isNamed("org.springframework.http.ResponseEntity",
                "org.springframework.http.HttpEntity", "java.util.Optional",
                "net.thevpc.nuts.util.NOptional", "net.thevpc.nuts.util.NCreated",
                "net.thevpc.nuts.util.NCreatedDto", "reactor.core.publisher.Mono",
                "reactor.core.publisher.Flux", "java.util.concurrent.Callable",
                "org.springframework.web.context.request.async.DeferredResult"))) {
            if (r.arguments.isEmpty()) {
                return JavaTypeRef.of("java.lang.Object");
            }
            r = r.arguments.get(0);
        }
        if (r != null && r.isNamed("void")) {
            return null;
        }
        return r;
    }

    private String responseCode(MethodDeclaration method, String httpMethod, Integer preferredStatus) {
        AnnotationExpr rs = AnnotationSupport.find(method, "ResponseStatus",
                "org.springframework.web.bind.annotation.ResponseStatus");
        if (rs != null) {
            String c = AnnotationSupport.string(rs, "code", null);
            if (c == null) {
                List<String> values = AnnotationSupport.enumNames(rs, "value");
                if (!values.isEmpty()) {
                    c = values.get(0);
                }
            }
            Integer n = statusFromEnum(c);
            if (n != null) {
                return String.valueOf(n);
            }
        }
        String body = method.toString();
        if (body.contains("createdVoid")) {
            return "201";
        }
        if (body.contains("created(") || body.contains("createdDto(")) {
            return "201";
        }
        if (body.contains("removedVoid")) {
            return "204";
        }
        if (body.contains("removed(")) {
            return "200";
        }
        if (body.contains("updated(")) {
            return "200";
        }
        if (body.contains("foundList(") || body.contains("foundOne(")
                || body.contains("foundOptional(") || body.contains("found(")
                || body.contains("ok(")) {
            return "200";
        }
        if (preferredStatus != null) {
            return String.valueOf(preferredStatus);
        }
        String n = method.getNameAsString().toLowerCase();
        if ("POST".equalsIgnoreCase(httpMethod)
                && (n.startsWith("add") || n.startsWith("create") || n.startsWith("insert"))) {
            return "201";
        }
        return "200";
    }

    private Integer statusFromEnum(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim().toUpperCase();
        if (v.matches("\\d{3}")) {
            return Integer.parseInt(v);
        }
        switch (v) {
            case "OK":
                return 200;
            case "CREATED":
                return 201;
            case "ACCEPTED":
                return 202;
            case "NO_CONTENT":
                return 204;
            case "BAD_REQUEST":
                return 400;
            case "UNAUTHORIZED":
                return 401;
            case "FORBIDDEN":
                return 403;
            case "NOT_FOUND":
                return 404;
            case "CONFLICT":
                return 409;
            case "INTERNAL_SERVER_ERROR":
                return 500;
            default:
                return null;
        }
    }

    private String docReturn(MethodDeclaration method) {
        DocResolver.DocInfo d = docs.methodDoc(method);
        return ApiBuilder.firstNonBlank(d.returnDescription, "Successful response");
    }

    private Map<String, String> explicitResponses(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        Map<String, String> all = new LinkedHashMap<>();
        for (AnnotationExpr a : node.getAnnotations()) {
            if (AnnotationSupport.matches(a, "ApiResponses", "io.swagger.annotations.ApiResponses")) {
                collectResponseAnnotations(AnnotationSupport.member(a, "value"), all);
            } else if (AnnotationSupport.matches(a, "ApiResponse", "io.swagger.annotations.ApiResponse",
                    "io.swagger.v3.oas.annotations.responses.ApiResponse")) {
                addResponse(a, all);
            } else if (AnnotationSupport.matches(a, "Operation", "io.swagger.v3.oas.annotations.Operation")) {
                collectResponseAnnotations(AnnotationSupport.member(a, "responses"), all);
            }
        }
        return all;
    }

    private void collectResponseAnnotations(Expression e, Map<String, String> all) {
        if (e == null) {
            return;
        }
        if (e instanceof com.github.javaparser.ast.expr.ArrayInitializerExpr) {
            for (Expression item : ((com.github.javaparser.ast.expr.ArrayInitializerExpr) e).getValues()) {
                collectResponseAnnotations(item, all);
            }
        } else if (e instanceof AnnotationExpr) {
            addResponse((AnnotationExpr) e, all);
        }
    }

    private void addResponse(AnnotationExpr a, Map<String, String> all) {
        String code = AnnotationSupport.string(a, "responseCode", null);
        if (code == null) {
            code = AnnotationSupport.string(a, "code", null);
        }
        if (code == null) {
            return;
        }
        if ("default".equalsIgnoreCase(code)) {
            code = "default";
        }
        String desc = ApiBuilder.firstNonBlank(
                AnnotationSupport.string(a, "description", null),
                AnnotationSupport.string(a, "message", null),
                REASONS.getOrDefault(code, "Response"));
        all.put(code, desc);
    }

    private NObjectElementBuilder schemaObject(NElement e) {
        NObjectElementBuilder b = ApiBuilder.obj();
        if (e != null && e.asObject().isPresent()) {
            for (net.thevpc.nuts.elem.NPairElement p : e.asObject().get().pairs()) {
                b.add(p.key(), p.value());
            }
        }
        return b;
    }

    private String operationId(MethodDeclaration method, String className, String methodName) {
        AnnotationExpr op = AnnotationSupport.find(method, "Operation", "io.swagger.v3.oas.annotations.Operation");
        if (op != null) {
            String id = AnnotationSupport.string(op, "operationId", null);
            if (!ApiBuilder.isBlank(id) && !"##default".equals(id)) {
                return id;
            }
        }
        AnnotationExpr api = AnnotationSupport.find(method, "ApiOperation", "io.swagger.annotations.ApiOperation");
        if (api != null) {
            String id = AnnotationSupport.string(api, "nickname", null);
            if (!ApiBuilder.isBlank(id) && !"##default".equals(id)) {
                return id;
            }
        }
        String c = className.endsWith("WS") ? className.substring(0, className.length() - 2)
                : className.endsWith("Controller") ? className.substring(0, className.length() - 10)
                : className;
        return c + "." + methodName;
    }

    private String classGroup(ClassOrInterfaceDeclaration cd) {
        String g = tagName(AnnotationSupport.find(cd, "Tag", "io.swagger.v3.oas.annotations.tags.Tag"));
        if (g != null) {
            return g;
        }
        AnnotationExpr tags = AnnotationSupport.find(cd, "Tags", "io.swagger.v3.oas.annotations.tags.Tags");
        if (tags != null) {
            g = tagName(AnnotationSupport.member(tags, "value"));
            if (g != null) {
                return g;
            }
        }
        AnnotationExpr api = AnnotationSupport.find(cd, "Api", "io.swagger.annotations.Api");
        if (api != null) {
            List<String> list = AnnotationSupport.strings(api, "tags");
            if (!list.isEmpty()) {
                return list.get(0);
            }
            String v = AnnotationSupport.string(api, "value", null);
            if (!ApiBuilder.isBlank(v)) {
                return v;
            }
        }
        AnnotationExpr noapi = AnnotationSupport.find(cd, "NoApiGroup", "net.thevpc.noapi.annotations.NoApiGroup");
        if (noapi != null) {
            String v = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(v)) {
                return v;
            }
        }
        AnnotationExpr ui = AnnotationSupport.find(cd, "UIPath",
                "net.thevpc.protos.core.infra.decorator.UIPath");
        if (ui != null) {
            String v = AnnotationSupport.string(ui, "value", null);
            if (!ApiBuilder.isBlank(v)) {
                return v;
            }
        }
        AnnotationExpr ts = AnnotationSupport.find(cd, "TypeScriptService",
                "net.thevpc.protos.core.infra.decorator.TypeScriptService");
        if (ts != null) {
            String v = AnnotationSupport.string(ts, "value", null);
            if (!ApiBuilder.isBlank(v)) {
                return docs.humanize(v);
            }
        }
        return null;
    }

    private String methodGroup(MethodDeclaration method) {
        AnnotationExpr noapi = AnnotationSupport.find(method, "NoApiGroup", "net.thevpc.noapi.annotations.NoApiGroup");
        if (noapi != null) {
            String v = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(v)) {
                return v;
            }
        }
        AnnotationExpr tag = AnnotationSupport.find(method, "Tag", "io.swagger.v3.oas.annotations.tags.Tag");
        String g = tagName(tag);
        if (g != null) {
            return g;
        }
        AnnotationExpr op = AnnotationSupport.find(method, "Operation", "io.swagger.v3.oas.annotations.Operation");
        if (op != null) {
            List<String> list = AnnotationSupport.strings(op, "tags");
            if (!list.isEmpty()) {
                return list.get(0);
            }
        }
        return null;
    }

    private String tagName(AnnotationExpr a) {
        if (a == null) {
            return null;
        }
        String v = AnnotationSupport.string(a, "name", null);
        return ApiBuilder.isBlank(v) ? null : v;
    }

    private String tagName(Expression e) {
        if (e instanceof AnnotationExpr) {
            return tagName((AnnotationExpr) e);
        }
        if (e instanceof com.github.javaparser.ast.expr.ArrayInitializerExpr) {
            for (Expression item : ((com.github.javaparser.ast.expr.ArrayInitializerExpr) e).getValues()) {
                String s = tagName(item);
                if (s != null) {
                    return s;
                }
            }
        }
        return null;
    }

    private String defaultGroup(SourceIndex.SourceType st, ClassOrInterfaceDeclaration cd) {
        String s = st.simpleName;
        if (s.endsWith("WS")) {
            s = s.substring(0, s.length() - 2);
        } else if (s.endsWith("Controller")) {
            s = s.substring(0, s.length() - 10);
        } else if (s.endsWith("Resource")) {
            s = s.substring(0, s.length() - 8);
        }
        return docs.humanize(s);
    }

    private boolean isHidden(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        if (AnnotationSupport.has(node, "Hidden", "io.swagger.v3.oas.annotations.Hidden",
                "ApiIgnore", "springfox.documentation.annotations.ApiIgnore",
                "io.swagger.annotations.ApiIgnore", "NoApiIgnore", "net.thevpc.noapi.annotations.NoApiIgnore",
                "TypeScriptIgnore", "net.thevpc.protos.core.infra.decorator.TypeScriptIgnore",
                "GeneratorDiscard", "net.thevpc.protos.core.infra.decorator.GeneratorDiscard")) {
            return true;
        }
        AnnotationExpr doc = AnnotationSupport.find(node, "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
        return doc != null && Boolean.TRUE.equals(AnnotationSupport.bool(doc, "hidden", false));
    }

    private NElement bearerScheme() {
        return ApiBuilder.obj()
                .add("type", "http")
                .add("scheme", "bearer")
                .add("bearerFormat", "JWT")
                .build();
    }

    private void collectSecuritySchemes() {
        for (SourceIndex.SourceType st : index.types()) {
            AnnotationExpr a = AnnotationSupport.find(st.declaration, "SecurityScheme",
                    "io.swagger.v3.oas.annotations.security.SecurityScheme");
            if (a != null) {
                String name = AnnotationSupport.string(a, "name", null);
                if (!ApiBuilder.isBlank(name)) {
                    securitySchemes.put(name, securityScheme(a));
                }
            }
            AnnotationExpr sw2 = AnnotationSupport.find(st.declaration, "SecurityDefinition",
                    "io.swagger.annotations.SecurityDefinition");
            if (sw2 != null) {
                String name = AnnotationSupport.string(sw2, "name", null);
                if (!ApiBuilder.isBlank(name)) {
                    securitySchemes.put(name, securityScheme(sw2));
                }
            }
        }
    }

    private NElement securityScheme(AnnotationExpr a) {
        String type = firstEnum(a, "type");
        String t = type == null ? "" : type.trim().toUpperCase();
        NObjectElementBuilder b = ApiBuilder.obj();
        String desc = AnnotationSupport.string(a, "description", null);
        switch (t) {
            case "APIKEY":
                b.add("type", "apiKey");
                String paramName = AnnotationSupport.string(a, "paramName", null);
                b.add("name", ApiBuilder.firstNonBlank(paramName,
                        AnnotationSupport.string(a, "keyName", null),
                        "Authorization"));
                b.add("in", ApiBuilder.firstNonBlank(firstEnum(a, "in"), "header").toLowerCase());
                break;
            case "HTTP":
                b.add("type", "http");
                b.add("scheme", ApiBuilder.firstNonBlank(AnnotationSupport.string(a, "scheme", null), "bearer"));
                String bearer = AnnotationSupport.string(a, "bearerFormat", null);
                if (!ApiBuilder.isBlank(bearer)) {
                    b.add("bearerFormat", bearer);
                }
                break;
            case "OAUTH2":
                b.add("type", "oauth2");
                break;
            case "OPENIDCONNECT":
                b.add("type", "openIdConnect");
                String url = AnnotationSupport.string(a, "openIdConnectUrl", null);
                if (!ApiBuilder.isBlank(url)) {
                    b.add("openIdConnectUrl", url);
                }
                break;
            default:
                b.add("type", "http");
                b.add("scheme", "bearer");
                b.add("bearerFormat", "JWT");
                break;
        }
        if (!ApiBuilder.isBlank(desc)) {
            b.add("description", desc);
        }
        return b.build();
    }

    private String firstEnum(AnnotationExpr a, String key) {
        List<String> list = AnnotationSupport.enumNames(a, key);
        return list.isEmpty() ? null : list.get(0);
    }

    private boolean isSidecarSecure(String security) {
        if (ApiBuilder.isBlank(security)) {
            return false;
        }
        String s = security.trim().toLowerCase();
        return "true".equals(s) || "authorized".equals(s) || "bearer".equals(s)
                || "jwt".equals(s) || "required".equals(s);
    }

    private String sidecarParamDescription(KodorSidecar.Operation sc, Parameter p) {
        if (sc == null) {
            return null;
        }
        KodorSidecar.Param sp = sc.params.get(p.getNameAsString());
        if (sp == null || ApiBuilder.isBlank(sp.description)) {
            for (AnnotationExpr a : p.getAnnotations()) {
                String n = annotationName(a, null);
                if (n != null) {
                    sp = sc.params.get(n);
                    if (sp != null && !ApiBuilder.isBlank(sp.description)) {
                        break;
                    }
                }
            }
        }
        return sp == null ? null : sp.description;
    }

    private boolean isSecure(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        if (AnnotationSupport.has(node, "TypeScriptAuthorized",
                "net.thevpc.protos.core.infra.decorator.TypeScriptAuthorized",
                "PreAuthorize", "org.springframework.security.access.prepost.PreAuthorize",
                "Secured", "org.springframework.security.access.annotation.Secured",
                "RolesAllowed", "javax.annotation.security.RolesAllowed",
                "jakarta.annotation.security.RolesAllowed")) {
            return true;
        }
        return !explicitSecurity(node).isEmpty();
    }

    private List<String> explicitSecurity(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        List<String> all = new ArrayList<>();
        for (AnnotationExpr a : AnnotationSupport.findAll(node, "SecurityRequirement",
                "io.swagger.v3.oas.annotations.security.SecurityRequirement")) {
            String s = AnnotationSupport.string(a, "name", null);
            if (!ApiBuilder.isBlank(s)) {
                all.add(s);
            }
        }
        return all;
    }

    private boolean isIgnoredParameter(Parameter p) {
        String t = p.getTypeAsString();
        return "Principal".equals(JavaTypeRef.simpleNameOf(t))
                || "HttpServletRequest".equals(JavaTypeRef.simpleNameOf(t))
                || "HttpServletResponse".equals(JavaTypeRef.simpleNameOf(t))
                || "HttpSession".equals(JavaTypeRef.simpleNameOf(t))
                || "BindingResult".equals(JavaTypeRef.simpleNameOf(t))
                || "Errors".equals(JavaTypeRef.simpleNameOf(t))
                || "Pageable".equals(JavaTypeRef.simpleNameOf(t))
                || "Sort".equals(JavaTypeRef.simpleNameOf(t));
    }

    private boolean isMultipart(Type t) {
        String s = t.asString();
        return s.equals("MultipartFile") || s.equals("org.springframework.web.multipart.MultipartFile")
                || s.equals("List<MultipartFile>") || s.equals("List<org.springframework.web.multipart.MultipartFile>");
    }

    private AnnotationExpr findMapping(MethodDeclaration method) {
        for (AnnotationExpr a : method.getAnnotations()) {
            if (MAPPING_ANNOTATIONS.contains(a.getName().getIdentifier())) {
                return a;
            }
        }
        return null;
    }

    private List<String> mappingPaths(AnnotationExpr a) {
        if (a == null) {
            return new ArrayList<>();
        }
        List<String> all = new ArrayList<>(AnnotationSupport.strings(a, "value"));
        all.addAll(AnnotationSupport.strings(a, "path"));
        return all;
    }

    private List<String> httpMethods(AnnotationExpr a) {
        List<String> all = new ArrayList<>();
        String name = a.getName().getIdentifier();
        switch (name) {
            case "GetMapping":
                all.add("GET");
                return all;
            case "PostMapping":
                all.add("POST");
                return all;
            case "PutMapping":
                all.add("PUT");
                return all;
            case "DeleteMapping":
                all.add("DELETE");
                return all;
            case "PatchMapping":
                all.add("PATCH");
                return all;
            case "RequestMapping":
                List<String> enums = AnnotationSupport.enumNames(a, "method");
                for (String e : enums) {
                    all.add(e.toUpperCase().replace("REQUESTMETHOD.", ""));
                }
                return all;
            default:
                return all;
        }
    }

    private String firstConsumes(AnnotationExpr a) {
        List<String> v = AnnotationSupport.strings(a, "consumes");
        return v.isEmpty() ? null : v.get(0);
    }

    private String firstProduces(AnnotationExpr a) {
        List<String> v = AnnotationSupport.strings(a, "produces");
        return v.isEmpty() ? null : v.get(0);
    }

    private String annotationName(AnnotationExpr a, String def) {
        if (a == null) {
            return def;
        }
        String v = AnnotationSupport.string(a, "value", null);
        if (ApiBuilder.isBlank(v) || "##default".equals(v)) {
            v = AnnotationSupport.string(a, "name", null);
        }
        return ApiBuilder.isBlank(v) || "##default".equals(v) ? def : v;
    }

    private NElement exampleOf(Parameter p) {
        AnnotationExpr pa = AnnotationSupport.find(p, "Parameter", "io.swagger.v3.oas.annotations.Parameter");
        if (pa != null) {
            Expression e = AnnotationSupport.member(pa, "example");
            if (e != null) {
                return ApiBuilder.str(AnnotationSupport.expressionString(e));
            }
        }
        AnnotationExpr api = AnnotationSupport.find(p, "ApiParam", "io.swagger.annotations.ApiParam");
        if (api != null) {
            String s = AnnotationSupport.string(api, "example", null);
            if (!ApiBuilder.isBlank(s)) {
                return ApiBuilder.str(s);
            }
        }
        AnnotationExpr example = AnnotationSupport.find(p, "NoApiExample", "net.thevpc.noapi.annotations.NoApiExample");
        if (example != null) {
            String s = AnnotationSupport.string(example, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return ApiBuilder.str(s);
            }
        }
        AnnotationExpr noapiParam = AnnotationSupport.find(p, "NoApiParam", "net.thevpc.noapi.annotations.NoApiParam");
        if (noapiParam != null) {
            String s = AnnotationSupport.string(noapiParam, "example", null);
            if (!ApiBuilder.isBlank(s)) {
                return ApiBuilder.str(s);
            }
        }
        return null;
    }

    private Set<String> annotationNames(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        Set<String> all = new LinkedHashSet<>();
        for (AnnotationExpr a : node.getAnnotations()) {
            String fqn = a.getNameAsString();
            all.add(fqn);
            all.add(AnnotationSupport.simpleName(fqn));
        }
        return all;
    }

    private Map<String, JavaTypeRef> methodTypeVars(ClassOrInterfaceDeclaration cd, MethodDeclaration method) {
        Map<String, JavaTypeRef> map = new LinkedHashMap<>();
        // method-level type variables are rare in controllers; bind them to Object
        for (com.github.javaparser.ast.type.TypeParameter tp : method.getTypeParameters()) {
            map.put(tp.getNameAsString(), JavaTypeRef.of("java.lang.Object"));
        }
        return map;
    }

    private List<String> pathVariables(String path) {
        List<String> all = new ArrayList<>();
        if (path == null) {
            return all;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{([^}/:]+)}").matcher(path);
        while (m.find()) {
            all.add(m.group(1));
        }
        return all;
    }

    private String joinPath(String base, String method) {
        String b = base == null ? "" : base.trim();
        String m = method == null ? "" : method.trim();
        if (b.isEmpty() && m.isEmpty()) {
            return "/";
        }
        if (!b.startsWith("/")) {
            b = "/" + b;
        }
        while (b.endsWith("/") && b.length() > 1) {
            b = b.substring(0, b.length() - 1);
        }
        while (m.startsWith("/")) {
            m = m.substring(1);
        }
        String r = b + (m.isEmpty() ? "" : ("/" + m));
        r = r.replaceAll("/{2,}", "/");
        if (!r.startsWith("/")) {
            r = "/" + r;
        }
        return r;
    }

    private ModuleInfo detectModule() {
        ModuleInfo m = new ModuleInfo();
        for (String source : config.sources) {
            NPath p = NPath.of(source);
            NPath dir = p.isDirectory() ? p : p.parent();
            for (int i = 0; i < 8 && dir != null; i++) {
                NPath descriptor = dir.resolve("protos-module.json");
                if (descriptor.exists()) {
                    try {
                        NObjectElement o = net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats
                                .read(descriptor, net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat.JSON)
                                .asObject().get();
                        String name = o.getStringValue("name").orNull();
                        String id = o.getStringValue("id").orNull();
                        if (!ApiBuilder.isBlank(name)) {
                            m.title = name.replaceFirst("^Protos\\s*::\\s*Module\\s*", "").trim();
                        }
                        if (!ApiBuilder.isBlank(id) && id.indexOf('#') >= 0) {
                            m.version = id.substring(id.indexOf('#') + 1);
                        }
                        m.documentId = slug(ApiBuilder.firstNonBlank(m.title, "api"));
                        m.moduleRoot = dir;
                        m.moduleId = id;
                        net.thevpc.nuts.elem.NArrayElement deps = o.getArray("dependencies").orElse(null);
                        if (deps != null) {
                            for (NElement d : deps) {
                                String s = d.asStringValue().orNull();
                                if (!ApiBuilder.isBlank(s)) {
                                    m.dependencies.add(s);
                                }
                            }
                        }
                        return m;
                    } catch (RuntimeException ex) {
                        diagnostics.warn(descriptor.toString(), "cannot read module descriptor: " + ex.getMessage());
                    }
                }
                dir = dir.parent();
            }
        }
        return m;
    }

    private void autoAddSchemaSources(ModuleInfo module) {
        if (module == null || module.moduleRoot == null) {
            return;
        }
        NPath group = module.moduleRoot.parent();
        NPath catalogRoot = group == null ? null : group.parent();
        if (catalogRoot == null || !catalogRoot.exists()) {
            return;
        }
        Map<String, NPath> catalog = new LinkedHashMap<>();
        try {
            for (NPath descriptor : catalogRoot.walk(4)
                    .filter(x -> x.isRegularFile() && x.name().equals("protos-module.json")).toList()) {
                try {
                    NObjectElement o = net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats
                            .read(descriptor, net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat.JSON)
                            .asObject().get();
                    NPath dir = descriptor.parent();
                    String id = o.getStringValue("id").orNull();
                    String name = o.getStringValue("name").orNull();
                    if (id != null) {
                        catalog.put(id.toLowerCase(), dir);
                        int hash = id.indexOf('#');
                        if (hash > 0) {
                            catalog.put(id.substring(0, hash).toLowerCase(), dir);
                        }
                        int colon = id.indexOf(':');
                        if (colon >= 0) {
                            String tail = id.substring(colon + 1);
                            int h = tail.indexOf('#');
                            catalog.put((h > 0 ? tail.substring(0, h) : tail).toLowerCase(), dir);
                        }
                    }
                    if (name != null) {
                        catalog.put(name.toLowerCase(), dir);
                    }
                    catalog.put(dir.name().toLowerCase(), dir);
                } catch (RuntimeException ex) {
                    diagnostics.warn(descriptor.toString(), "cannot read module descriptor: " + ex.getMessage());
                }
            }
        } catch (RuntimeException ex) {
            diagnostics.warn(catalogRoot.toString(), "cannot scan module catalog: " + ex.getMessage());
        }
        for (String dep : module.dependencies) {
            NPath dir = catalog.get(dep.toLowerCase());
            if (dir == null) {
                String d = dep.toLowerCase();
                for (Map.Entry<String, NPath> e : catalog.entrySet()) {
                    if (e.getKey().endsWith(":" + d) || e.getKey().endsWith("/" + d)
                            || e.getKey().contains(d)) {
                        dir = e.getValue();
                        break;
                    }
                }
            }
            if (dir != null) {
                config.addSchemaSource(dir.toString());
            } else {
                diagnostics.info(null, "dependency module not found in catalog: " + dep);
            }
        }
        // protos core types are not listed as module dependencies
        NPath up = module.moduleRoot;
        for (int i = 0; i < 6 && up != null; i++) {
            NPath coreInfra = up.resolve("protos-factory/core/infra");
            if (coreInfra.exists()) {
                config.addSchemaSource(coreInfra.toString());
                break;
            }
            up = up.parent();
        }
    }

    private boolean underRoots(String file, Set<String> roots) {
        if (roots == null || roots.isEmpty() || file == null) {
            return true;
        }
        String f = NPath.of(file).normalize().toAbsolute().toString();
        for (String r : roots) {
            if (f.equals(r) || f.startsWith(r + "/") || f.startsWith(r + "\\")) {
                return true;
            }
        }
        return false;
    }

    private static String slug(String s) {
        if (s == null) {
            return "api";
        }
        String v = s.toLowerCase().replaceAll("[^a-z0-9]+", "-");
        v = v.replaceAll("^-+|-+$", "");
        return v.isEmpty() ? "api" : v;
    }

    public static class ScanResult {
        private final NElement document;
        private final ScanDiagnostics diagnostics;
        private final int operationCount;
        private final Set<String> schemas;

        public ScanResult(NElement document, ScanDiagnostics diagnostics, int operationCount, Set<String> schemas) {
            this.document = document;
            this.diagnostics = diagnostics;
            this.operationCount = operationCount;
            this.schemas = schemas;
        }

        public NElement document() {
            return document;
        }

        public ScanDiagnostics diagnostics() {
            return diagnostics;
        }

        public int operationCount() {
            return operationCount;
        }

        public Set<String> schemas() {
            return schemas;
        }
    }

    private static class ModuleInfo {
        String title;
        String version;
        String description;
        String documentId;
        String moduleId;
        NPath moduleRoot;
        final List<String> dependencies = new ArrayList<>();
    }

    private static class ParamSpec {
        String name;
        String in;
        String description;
        boolean required;
        boolean deprecated;
        JavaTypeRef type;
        String defaultValue;
        NElement example;
    }

    private static class BodySpec {
        JavaTypeRef type;
        String description;
        boolean required;
        String contentType;
        boolean multipart;
        NElement example;
    }
}
