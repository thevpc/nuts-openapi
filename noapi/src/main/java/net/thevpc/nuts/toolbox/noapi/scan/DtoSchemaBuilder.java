package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NObjectElementBuilder;
import net.thevpc.nuts.toolbox.noapi.scan.SourceIndex.SourceType;

import java.util.*;

/**
 * Builds OpenAPI component schemas from Java DTOs. Inheritance is flattened because the PDF
 * generator's OpenAPI parser understands plain objects, arrays, enums and references but not
 * {@code allOf}/{@code oneOf}.
 */
public class DtoSchemaBuilder {

    private static final Set<String> SKIP_ANNOTATIONS = new LinkedHashSet<>(Arrays.asList(
            "JsonIgnore", "com.fasterxml.jackson.annotation.JsonIgnore",
            "TypeScriptIgnore", "net.thevpc.protos.core.infra.decorator.TypeScriptIgnore",
            "InternalField", "net.thevpc.protos.core.infra.decorator.InternalField",
            "NotStoredInDB", "net.thevpc.protos.core.infra.decorator.NotStoredInDB",
            "GeneratorDiscard", "net.thevpc.protos.core.infra.decorator.GeneratorDiscard",
            "JsonBackReference", "com.fasterxml.jackson.annotation.JsonBackReference"
    ));

    private final SourceIndex index;
    private final ScanDiagnostics diagnostics;
    private final DocResolver docs;
    private final NObjectElementBuilder schemas = ApiBuilder.obj();
    private final Map<String, String> fqnToName = new LinkedHashMap<>();
    private final Map<String, String> nameToFqn = new LinkedHashMap<>();
    private final Set<String> building = new LinkedHashSet<>();
    private final Set<String> built = new LinkedHashSet<>();
    private final Set<String> referenced = new LinkedHashSet<>();

    public DtoSchemaBuilder(SourceIndex index, ScanDiagnostics diagnostics, DocResolver docs) {
        this.index = index;
        this.diagnostics = diagnostics;
        this.docs = docs;
    }

    public NObjectElementBuilder schemas() {
        return schemas;
    }

    public Set<String> referencedSchemas() {
        return Collections.unmodifiableSet(referenced);
    }

    public String schemaNameFor(SourceType st) {
        if (st == null) {
            return null;
        }
        String existing = fqnToName.get(st.fqn);
        if (existing != null) {
            return existing;
        }
        String explicit = explicitSchemaName(st.declaration);
        String name = explicit;
        if (name == null || name.trim().isEmpty()) {
            name = st.simpleName;
        }
        String base = name;
        String owner = nameToFqn.get(name);
        if (owner != null && !owner.equals(st.fqn)) {
            // collision: prefix with the enclosing type or the last package segment
            String candidate = st.fqn;
            if (st.packageName != null && candidate.startsWith(st.packageName + ".")) {
                candidate = candidate.substring(st.packageName.length() + 1);
            }
            candidate = candidate.replace('.', '_');
            name = candidate;
            int i = 2;
            while (nameToFqn.containsKey(name) && !nameToFqn.get(name).equals(st.fqn)) {
                name = candidate + "_" + i++;
            }
            diagnostics.warn(st.file, "schema name collision for '" + base + "', using '" + name + "'");
        }
        fqnToName.put(st.fqn, name);
        nameToFqn.put(name, st.fqn);
        return name;
    }

    private String explicitSchemaName(TypeDeclaration<?> declaration) {
        AnnotationExpr noapi = AnnotationSupport.find(declaration, "NoApiName", "net.thevpc.noapi.annotations.NoApiName");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr schema = AnnotationSupport.find(declaration, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            String s = AnnotationSupport.string(schema, "name", null);
            if (!ApiBuilder.isBlank(s) && !"##default".equals(s)) {
                return s;
            }
        }
        AnnotationExpr apiModel = AnnotationSupport.find(declaration, "ApiModel", "io.swagger.annotations.ApiModel");
        if (apiModel != null) {
            String s = AnnotationSupport.string(apiModel, "value", null);
            if (!ApiBuilder.isBlank(s) && !"##default".equals(s)) {
                return s;
            }
        }
        return null;
    }

    /**
     * Return the OpenAPI schema for a Java type, registering component schemas on demand.
     */
    public NElement schema(JavaTypeRef type, CompilationUnit cu, Map<String, JavaTypeRef> typeVars, String context) {
        if (type == null) {
            return ApiBuilder.obj().add("type", "object").build();
        }
        if (type.array || type.arrayDimensions > 0) {
            JavaTypeRef component = SourceIndex.copy(type);
            component.array = false;
            component.arrayDimensions = Math.max(0, component.arrayDimensions - 1);
            return ApiBuilder.obj()
                    .add("type", "array")
                    .add("items", schema(component, cu, typeVars, context))
                    .build();
        }
        if (type.isCollection()) {
            JavaTypeRef item = type.arguments.isEmpty()
                    ? JavaTypeRef.of("java.lang.Object") : type.arguments.get(0);
            return ApiBuilder.obj()
                    .add("type", "array")
                    .add("items", schema(item, cu, typeVars, context))
                    .build();
        }
        if (type.isMap()) {
            JavaTypeRef value = type.arguments.size() >= 2
                    ? type.arguments.get(1) : JavaTypeRef.of("java.lang.Object");
            return ApiBuilder.obj()
                    .add("type", "object")
                    .add("additionalProperties", schema(value, cu, typeVars, context))
                    .build();
        }
        if (type.isOptional()) {
            return schema(type.unwrapOptional(), cu, typeVars, context);
        }
        if (type.isNamed("net.thevpc.nuts.util.NCreated", "net.thevpc.nuts.util.NCreatedDto",
                "org.springframework.http.ResponseEntity", "org.springframework.http.HttpEntity",
                "java.util.concurrent.Callable", "org.springframework.web.context.request.async.DeferredResult")) {
            if (!type.arguments.isEmpty()) {
                return schema(type.arguments.get(0), cu, typeVars, context);
            }
            return ApiBuilder.obj().add("type", "object").build();
        }
        SourceType st = index.byFqn(type.fqn);
        if (st != null) {
            if (st.isEnum()) {
                String name = schemaNameFor(st);
                ensureEnum(st);
                referenced.add(name);
                return ref(name);
            }
            if (st.isClass() || st.isRecord()) {
                String name = schemaNameFor(st);
                ensureClass(st, type.arguments);
                referenced.add(name);
                return ref(name);
            }
            // interfaces and annotations are not useful as schemas
            return ApiBuilder.obj().add("type", "object").build();
        }
        return externalSchema(type, context);
    }

    public NElement ref(String name) {
        return ApiBuilder.obj().add("$ref", "#/components/schemas/" + name).build();
    }

    private void register(String name, NElement schema) {
        if (!built.contains(name)) {
            schemas.add(name, schema);
            built.add(name);
        }
    }

    private void ensureEnum(SourceType st) {
        String name = schemaNameFor(st);
        if (built.contains(name)) {
            return;
        }
        EnumDeclaration ed = st.asEnum();
        NObjectElementBuilder b = ApiBuilder.obj().add("type", "string");
        NArrayElementBuilderHolder values = new NArrayElementBuilderHolder();
        for (EnumConstantDeclaration c : ed.getEntries()) {
            values.add(c.getNameAsString());
        }
        b.add("enum", values.build());
        String desc = docs.typeDoc(ed);
        if (!ApiBuilder.isBlank(desc)) {
            b.add("description", desc);
        }
        if (AnnotationSupport.has(ed, "Deprecated", "java.lang.Deprecated")) {
            b.add("deprecated", true);
        }
        register(name, b.build());
    }

    private void ensureClass(SourceType st, List<JavaTypeRef> actualArgs) {
        String name = schemaNameFor(st);
        if (built.contains(name) || building.contains(st.fqn)) {
            return;
        }
        building.add(st.fqn);
        try {
            Map<String, JavaTypeRef> typeVars = index.typeVariables(st, actualArgs);
            LinkedHashMap<String, FieldModel> fields = new LinkedHashMap<>();
            collectFields(st, typeVars, fields, new LinkedHashSet<>());

            NObjectElementBuilder b = ApiBuilder.obj();
            String desc = docs.typeDoc(st.declaration);
            if (!ApiBuilder.isBlank(desc)) {
                b.add("description", desc);
            }
            if (AnnotationSupport.has(st.declaration, "Deprecated", "java.lang.Deprecated")) {
                b.add("deprecated", true);
            }
            b.add("type", "object");
            NElement classExample = example(st.declaration);
            if (classExample != null) {
                b.add("example", classExample);
            }
            NObjectElementBuilder properties = ApiBuilder.obj();
            NArrayElementBuilderHolder required = new NArrayElementBuilderHolder();
            AnnotationExpr classSchema = AnnotationSupport.find(st.declaration, "Schema",
                    "io.swagger.v3.oas.annotations.media.Schema");
            if (classSchema != null) {
                for (String rp : AnnotationSupport.strings(classSchema, "requiredProperties")) {
                    if (!ApiBuilder.isBlank(rp)) {
                        required.add(rp);
                    }
                }
            }
            for (FieldModel f : fields.values()) {
                NObjectElementBuilder p = ApiBuilder.obj();
                NElement ps = f.schema;
                if (ps != null && ps.asObject().isPresent()) {
                    for (net.thevpc.nuts.elem.NPairElement pair : ps.asObject().get().pairs()) {
                        p.add(pair.key(), pair.value());
                    }
                }
                if (!ApiBuilder.isBlank(f.description)) {
                    p.add("description", f.description);
                }
                if (f.deprecated) {
                    p.add("deprecated", true);
                }
                if (f.example != null) {
                    p.add("example", f.example);
                }
                if (f.defaultValue != null) {
                    p.add("default", f.defaultValue);
                }
                addConstraint(p, "minLength", f.minLength);
                addConstraint(p, "maxLength", f.maxLength);
                addConstraint(p, "minimum", f.minimum);
                addConstraint(p, "maximum", f.maximum);
                addConstraint(p, "pattern", f.pattern);
                properties.add(f.name, p.build());
                if (f.required) {
                    required.add(f.name);
                }
            }
            b.add("properties", properties.build());
            if (!required.isEmpty()) {
                b.add("required", required.build());
            }
            register(name, b.build());
        } finally {
            building.remove(st.fqn);
        }
    }

    private void addConstraint(NObjectElementBuilder p, String name, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof Integer) {
            p.add(name, (Integer) value);
        } else if (value instanceof Number) {
            p.add(name, ((Number) value).doubleValue());
        } else {
            String s = String.valueOf(value);
            try {
                if (s.indexOf('.') >= 0) {
                    p.add(name, Double.parseDouble(s));
                } else {
                    p.add(name, Integer.parseInt(s));
                }
            } catch (NumberFormatException ex) {
                p.add(name, s);
            }
        }
    }

    private void collectFields(SourceType st, Map<String, JavaTypeRef> typeVars,
                               LinkedHashMap<String, FieldModel> out, Set<String> visiting) {
        if (st == null || !visiting.add(st.fqn)) {
            return;
        }
        // superclass first so inherited fields appear first
        if (st.declaration instanceof ClassOrInterfaceDeclaration) {
            ClassOrInterfaceDeclaration cd = (ClassOrInterfaceDeclaration) st.declaration;
            if (!cd.getExtendedTypes().isEmpty()) {
                Type superType = cd.getExtendedTypes().get(0);
                JavaTypeRef superRef = index.resolveType(superType, st.cu, typeVars);
                SourceType superSt = index.byFqn(superRef.fqn);
                if (superSt != null) {
                    Map<String, JavaTypeRef> superVars = index.typeVariables(superSt, superRef.arguments);
                    collectFields(superSt, superVars, out, visiting);
                }
            }
            for (BodyDeclaration<?> member : cd.getMembers()) {
                if (member instanceof FieldDeclaration) {
                    FieldDeclaration fd = (FieldDeclaration) member;
                    if (fd.isStatic() || fd.hasModifier(Modifier.Keyword.TRANSIENT)) {
                        continue;
                    }
                    for (VariableDeclarator v : fd.getVariables()) {
                        FieldModel f = fieldModel(fd, v, st.cu, typeVars);
                        if (f != null && !out.containsKey(f.name)) {
                            out.put(f.name, f);
                        }
                    }
                }
            }
        } else if (st.declaration instanceof RecordDeclaration) {
            RecordDeclaration rd = (RecordDeclaration) st.declaration;
            for (Parameter p : rd.getParameters()) {
                FieldModel f = recordFieldModel(p, st.cu, typeVars);
                if (f != null && !out.containsKey(f.name)) {
                    out.put(f.name, f);
                }
            }
        }
    }

    private FieldModel fieldModel(FieldDeclaration fd, VariableDeclarator v,
                                  CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        if (isSkipped(fd)) {
            return null;
        }
        AnnotationExpr hidden = AnnotationSupport.find(fd, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (hidden != null && Boolean.TRUE.equals(AnnotationSupport.bool(hidden, "hidden", false))) {
            return null;
        }
        AnnotationExpr apiHidden = AnnotationSupport.find(fd, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        if (apiHidden != null && Boolean.TRUE.equals(AnnotationSupport.bool(apiHidden, "hidden", false))) {
            return null;
        }
        FieldModel f = new FieldModel();
        f.name = jsonName(fd, v);
        f.type = index.resolveType(v.getType(), cu, typeVars);
        f.description = docs.fieldDoc(fd, v);
        f.required = isRequired(fd);
        f.deprecated = AnnotationSupport.has(fd, "Deprecated", "java.lang.Deprecated");
        f.example = example(fd);
        f.defaultValue = defaultValue(fd);
        f.annotationNode = fd;
        readConstraints(f, fd);
        f.schema = effectiveSchema(f, cu, typeVars);
        return f;
    }

    private FieldModel recordFieldModel(Parameter p, CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        if (isSkipped(p)) {
            return null;
        }
        AnnotationExpr hidden = AnnotationSupport.find(p, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (hidden != null && Boolean.TRUE.equals(AnnotationSupport.bool(hidden, "hidden", false))) {
            return null;
        }
        FieldModel f = new FieldModel();
        AnnotationExpr json = AnnotationSupport.find(p, "JsonProperty", "com.fasterxml.jackson.annotation.JsonProperty");
        f.name = json == null ? p.getNameAsString() : AnnotationSupport.string(json, "value", p.getNameAsString());
        f.type = index.resolveType(p.getType(), cu, typeVars);
        AnnotationExpr schema = AnnotationSupport.find(p, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        f.description = schema == null ? null : AnnotationSupport.string(schema, "description", null);
        if (f.description == null) {
            f.description = docs.humanize(p.getNameAsString());
        }
        f.required = isRequired(p);
        f.deprecated = AnnotationSupport.has(p, "Deprecated", "java.lang.Deprecated");
        f.example = example(p);
        f.defaultValue = defaultValue(p);
        f.annotationNode = p;
        readConstraints(f, p);
        f.schema = effectiveSchema(f, cu, typeVars);
        return f;
    }

    private NElement effectiveSchema(FieldModel f, CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        AnnotationExpr schema = AnnotationSupport.find(f.annotationNode, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            List<String> impl = AnnotationSupport.classNames(schema, "implementation");
            if (!impl.isEmpty()) {
                String fqn = index.resolveName(impl.get(0), cu);
                return schema(JavaTypeRef.of(fqn), cu, typeVars, "schema implementation");
            }
        }
        return schema(f.type, cu, typeVars, "field " + f.name);
    }

    private boolean isSkipped(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        if (node == null) {
            return false;
        }
        if (AnnotationSupport.has(node, "NoApiIgnore", "net.thevpc.noapi.annotations.NoApiIgnore")) {
            return true;
        }
        AnnotationExpr noapiDoc = AnnotationSupport.find(node, "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
        if (noapiDoc != null && Boolean.TRUE.equals(AnnotationSupport.bool(noapiDoc, "hidden", false))) {
            return true;
        }
        for (String a : SKIP_ANNOTATIONS) {
            if (AnnotationSupport.has(node, a)) {
                return true;
            }
        }
        return false;
    }

    private String jsonName(FieldDeclaration fd, VariableDeclarator v) {
        AnnotationExpr noapi = AnnotationSupport.find(fd, "NoApiName", "net.thevpc.noapi.annotations.NoApiName");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr json = AnnotationSupport.find(fd, "JsonProperty", "com.fasterxml.jackson.annotation.JsonProperty",
                "com.google.gson.annotations.SerializedName");
        if (json != null) {
            String s = AnnotationSupport.string(json, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr schema = AnnotationSupport.find(fd, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            String s = AnnotationSupport.string(schema, "name", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr api = AnnotationSupport.find(fd, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        if (api != null) {
            String s = AnnotationSupport.string(api, "name", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        return v.getNameAsString();
    }

    private boolean isRequired(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> v) {
        String[] requiredAnnotations = new String[]{
                "NotNull", "javax.validation.constraints.NotNull", "jakarta.validation.constraints.NotNull",
                "NotBlank", "javax.validation.constraints.NotBlank", "jakarta.validation.constraints.NotBlank",
                "NotEmpty", "javax.validation.constraints.NotEmpty", "jakarta.validation.constraints.NotEmpty",
                "NonNull", "net.thevpc.protos.core.infra.decorator.NonNull", "lombok.NonNull"
        };
        for (String a : requiredAnnotations) {
            if (AnnotationSupport.has(v, a)) {
                return true;
            }
        }
        AnnotationExpr schema = AnnotationSupport.find(v, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null && Boolean.TRUE.equals(AnnotationSupport.bool(schema, "required", false))) {
            return true;
        }
        AnnotationExpr api = AnnotationSupport.find(v, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        if (api != null && Boolean.TRUE.equals(AnnotationSupport.bool(api, "required", false))) {
            return true;
        }
        AnnotationExpr json = AnnotationSupport.find(v, "JsonProperty", "com.fasterxml.jackson.annotation.JsonProperty");
        if (json != null && Boolean.TRUE.equals(AnnotationSupport.bool(json, "required", false))) {
            return true;
        }
        return false;
    }

    private NElement example(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> v) {
        AnnotationExpr schema = AnnotationSupport.find(v, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            Expression e = AnnotationSupport.member(schema, "example");
            if (e != null) {
                return primitiveElement(AnnotationSupport.expressionString(e));
            }
        }
        AnnotationExpr api = AnnotationSupport.find(v, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        if (api != null) {
            String s = AnnotationSupport.string(api, "example", null);
            if (!ApiBuilder.isBlank(s)) {
                return primitiveElement(s);
            }
        }
        AnnotationExpr parameter = AnnotationSupport.find(v, "Parameter", "io.swagger.v3.oas.annotations.Parameter");
        if (parameter != null) {
            Expression e = AnnotationSupport.member(parameter, "example");
            if (e != null) {
                return primitiveElement(AnnotationSupport.expressionString(e));
            }
        }
        AnnotationExpr noapi = AnnotationSupport.find(v, "NoApiExample", "net.thevpc.noapi.annotations.NoApiExample");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return primitiveElement(s);
            }
        }
        return null;
    }

    private NElement defaultValue(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> v) {
        AnnotationExpr schema = AnnotationSupport.find(v, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            String s = AnnotationSupport.string(schema, "defaultValue", null);
            if (!ApiBuilder.isBlank(s) && !"##default".equals(s)) {
                return primitiveElement(s);
            }
        }
        AnnotationExpr api = AnnotationSupport.find(v, "ApiModelProperty", "io.swagger.annotations.ApiModelProperty");
        if (api != null) {
            String s = AnnotationSupport.string(api, "defaultValue", null);
            if (!ApiBuilder.isBlank(s)) {
                return primitiveElement(s);
            }
        }
        return null;
    }

    private void readConstraints(FieldModel f, com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> v) {
        AnnotationExpr schema = AnnotationSupport.find(v, "Schema", "io.swagger.v3.oas.annotations.media.Schema");
        if (schema != null) {
            f.minLength = number(schema, "minLength");
            f.maxLength = number(schema, "maxLength");
            f.minimum = number(schema, "minimum");
            f.maximum = number(schema, "maximum");
            String p = AnnotationSupport.string(schema, "pattern", null);
            if (!ApiBuilder.isBlank(p)) {
                f.pattern = p;
            }
        }
        AnnotationExpr size = AnnotationSupport.find(v, "Size", "javax.validation.constraints.Size", "jakarta.validation.constraints.Size");
        if (size != null) {
            String min = number(size, "min");
            String max = number(size, "max");
            if (min != null) {
                f.minLength = min;
            }
            if (max != null) {
                f.maxLength = max;
            }
        }
        AnnotationExpr min = AnnotationSupport.find(v, "Min", "javax.validation.constraints.Min", "jakarta.validation.constraints.Min");
        if (min != null) {
            f.minimum = number(min, "value");
        }
        AnnotationExpr max = AnnotationSupport.find(v, "Max", "javax.validation.constraints.Max", "jakarta.validation.constraints.Max");
        if (max != null) {
            f.maximum = number(max, "value");
        }
        AnnotationExpr pattern = AnnotationSupport.find(v, "Pattern", "javax.validation.constraints.Pattern", "jakarta.validation.constraints.Pattern");
        if (pattern != null) {
            String p = AnnotationSupport.string(pattern, "regexp", null);
            if (!ApiBuilder.isBlank(p)) {
                f.pattern = p;
            }
        }
    }

    private String number(AnnotationExpr a, String key) {
        Expression e = AnnotationSupport.member(a, key);
        if (e == null) {
            return null;
        }
        String s = AnnotationSupport.expressionString(e);
        if ("-1".equals(s) || "0".equals(s) || "9223372036854775807".equals(s)) {
            return null;
        }
        return s;
    }

    private NElement primitiveElement(String s) {
        if (s == null) {
            return null;
        }
        if ("true".equals(s) || "false".equals(s)) {
            return ApiBuilder.bool(Boolean.parseBoolean(s));
        }
        try {
            if (s.indexOf('.') >= 0) {
                return NElement.ofDouble(Double.parseDouble(s));
            }
            return NElement.ofInt(Integer.parseInt(s));
        } catch (NumberFormatException ex) {
            return ApiBuilder.str(s);
        }
    }

    private NElement externalSchema(JavaTypeRef type, String context) {
        String n = type.fqn == null ? "" : type.fqn;
        String simple = type.simpleName == null ? JavaTypeRef.simpleNameOf(n) : type.simpleName;
        if (type.primitive) {
            switch (n) {
                case "boolean":
                    return ApiBuilder.obj().add("type", "boolean").build();
                case "char":
                    return ApiBuilder.obj().add("type", "string").build();
                case "byte":
                case "short":
                case "int":
                case "long":
                    return ApiBuilder.obj().add("type", "integer")
                            .add("format", "long".equals(n) ? "int64" : "int32").build();
                case "float":
                case "double":
                    return ApiBuilder.obj().add("type", "number")
                            .add("format", "double".equals(n) ? "double" : "float").build();
                case "void":
                    return null;
                default:
                    break;
            }
        }
        switch (simple) {
            case "String":
            case "CharSequence":
            case "Character":
                return ApiBuilder.obj().add("type", "string").build();
            case "Boolean":
                return ApiBuilder.obj().add("type", "boolean").build();
            case "Byte":
                return ApiBuilder.obj().add("type", "integer").add("format", "int32").build();
            case "Short":
                return ApiBuilder.obj().add("type", "integer").add("format", "int32").build();
            case "Integer":
                return ApiBuilder.obj().add("type", "integer").add("format", "int32").build();
            case "Long":
                return ApiBuilder.obj().add("type", "integer").add("format", "int64").build();
            case "Float":
                return ApiBuilder.obj().add("type", "number").add("format", "float").build();
            case "Double":
                return ApiBuilder.obj().add("type", "number").add("format", "double").build();
            case "BigDecimal":
                return ApiBuilder.obj().add("type", "number").build();
            case "BigInteger":
                return ApiBuilder.obj().add("type", "integer").build();
            case "Instant":
            case "LocalDateTime":
            case "OffsetDateTime":
            case "ZonedDateTime":
            case "Date":
            case "Calendar":
                return ApiBuilder.obj().add("type", "string").add("format", "date-time").build();
            case "LocalDate":
                return ApiBuilder.obj().add("type", "string").add("format", "date").build();
            case "LocalTime":
                return ApiBuilder.obj().add("type", "string").add("format", "time").build();
            case "UUID":
                return ApiBuilder.obj().add("type", "string").add("format", "uuid").build();
            case "URI":
            case "URL":
                return ApiBuilder.obj().add("type", "string").add("format", "uri").build();
            case "byte":
                return ApiBuilder.obj().add("type", "string").add("format", "byte").build();
            case "Resource":
            case "InputStream":
            case "InputStreamResource":
            case "MultipartFile":
                return ApiBuilder.obj().add("type", "string").add("format", "binary").build();
            default:
                break;
        }
        if (type.arrayDimensions > 0) {
            JavaTypeRef component = SourceIndex.copy(type);
            component.arrayDimensions--;
            component.array = false;
            return ApiBuilder.obj().add("type", "array")
                    .add("items", externalSchema(component, context)).build();
        }
        NObjectElementBuilder b = ApiBuilder.obj().add("type", "object");
        if (context != null && simple != null && !"Object".equals(simple)) {
            b.add("description", simple + " (source type not found in the scanned roots)");
        }
        return b.build();
    }

    private static class FieldModel {
        String name;
        JavaTypeRef type;
        NElement schema;
        String description;
        boolean required;
        boolean deprecated;
        NElement example;
        NElement defaultValue;
        String minLength;
        String maxLength;
        String minimum;
        String maximum;
        String pattern;
        com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> annotationNode;
    }

    private static class NArrayElementBuilderHolder {
        private final net.thevpc.nuts.elem.NArrayElementBuilder b = ApiBuilder.arr();

        void add(String s) {
            b.add(s);
        }

        boolean isEmpty() {
            return b.size() == 0;
        }

        NElement build() {
            return b.build();
        }
    }
}
