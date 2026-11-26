package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import net.thevpc.nuts.toolbox.noapi.scan.SourceIndex.SourceType;

import java.util.*;

/**
 * Promotes documentation from the service-api / service-impl layers to the generated WS
 * operation. Kodor generates the controller from the module/facade interface, so the hand-written
 * service method is often the only place where an operation has a Javadoc or a {@code @NoApi*}
 * annotation.
 *
 * <p>Resolution is deliberately lightweight: the controller's {@code @AppModuleWS},
 * {@code @AppFacadeWS}, {@code @TypeScriptService} and {@code @Autowired} fields identify the
 * service type; methods are matched by name, arity and parameter type names.</p>
 */
public class ServiceDocIndex {

    public static class MethodDoc {
        public String summary;
        public String description;
        public String returnDescription;
        public String group;
        public boolean hidden;
        public boolean deprecated;
        public final Map<String, String> params = new LinkedHashMap<>();
        public final Map<String, String> paramExamples = new LinkedHashMap<>();
        public final List<String> paramNames = new ArrayList<>();

        public String paramDescription(String controllerParamName, int index) {
            String s = params.get(controllerParamName);
            if (s != null) {
                return s;
            }
            if (index >= 0 && index < paramNames.size()) {
                return params.get(paramNames.get(index));
            }
            return null;
        }

        public String paramExample(String controllerParamName, int index) {
            String s = paramExamples.get(controllerParamName);
            if (s != null) {
                return s;
            }
            if (index >= 0 && index < paramNames.size()) {
                return paramExamples.get(paramNames.get(index));
            }
            return null;
        }
    }

    public static class ServiceDoc {
        public String group;
        public String description;
        public boolean hidden;
        public boolean deprecated;
        private final Map<String, List<MethodDocEntry>> byName = new LinkedHashMap<>();

        public MethodDoc find(MethodDeclaration controllerMethod, SourceIndex index) {
            List<MethodDocEntry> candidates = byName.get(controllerMethod.getNameAsString());
            if (candidates == null || candidates.isEmpty()) {
                return null;
            }
            MethodDocEntry best = null;
            int bestScore = -1;
            int controllerCount = controllerMethod.getParameters().size();
            for (MethodDocEntry candidate : candidates) {
                if (candidate.paramTypeNames.size() != controllerCount) {
                    continue;
                }
                int score = 0;
                for (int i = 0; i < controllerCount; i++) {
                    String a = controllerMethod.getParameter(i).getTypeAsString();
                    String b = candidate.paramTypeNames.get(i);
                    if (a.equals(b)) {
                        score += 3;
                    } else if (a.endsWith(b) || b.endsWith(a)) {
                        score += 1;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            if (best == null) {
                // no type-compatible overload: only accept an unambiguous name match
                for (MethodDocEntry candidate : candidates) {
                    if (candidate.paramTypeNames.size() == controllerCount) {
                        if (best != null) {
                            return null;
                        }
                        best = candidate;
                    }
                }
            }
            return best == null ? null : best.doc;
        }
    }

    private static class MethodDocEntry {
        final MethodDoc doc;
        final List<String> paramTypeNames = new ArrayList<>();

        MethodDocEntry(MethodDoc doc) {
            this.doc = doc;
        }
    }

    private final SourceIndex index;
    private final ClassFileIndex binaries;
    private final DocResolver docs;
    private final ScanDiagnostics diagnostics;

    public ServiceDocIndex(SourceIndex index, ClassFileIndex binaries, DocResolver docs, ScanDiagnostics diagnostics) {
        this.index = index;
        this.binaries = binaries;
        this.docs = docs;
        this.diagnostics = diagnostics;
    }

    public ServiceDoc resolve(SourceType controller, ClassOrInterfaceDeclaration cd) {
        ServiceDoc result = new ServiceDoc();
        List<String> interfaceFqns = resolveServiceTypeFqns(cd);
        if (interfaceFqns.isEmpty()) {
            return result;
        }

        List<SourceType> sourceInterfaces = new ArrayList<>();
        List<ClassFileIndex.BinaryClass> binaryInterfaces = new ArrayList<>();
        LinkedHashSet<String> seenImpls = new LinkedHashSet<>();
        List<SourceType> sourceImpls = new ArrayList<>();
        List<ClassFileIndex.BinaryClass> binaryImpls = new ArrayList<>();

        for (String fqn : interfaceFqns) {
            SourceType si = index.byFqn(fqn);
            if (si != null) {
                sourceInterfaces.add(si);
            }
            ClassFileIndex.BinaryClass bi = binaries.byFqn(fqn);
            if (bi != null) {
                binaryInterfaces.add(bi);
            }
            for (SourceType impl : findImplementations(fqn)) {
                if (seenImpls.add(impl.fqn)) {
                    sourceImpls.add(impl);
                }
            }
            for (ClassFileIndex.BinaryClass impl : binaries.findImplementations(fqn)) {
                if (seenImpls.add(impl.fqn)) {
                    binaryImpls.add(impl);
                }
            }
        }
        if (sourceInterfaces.isEmpty() && binaryInterfaces.isEmpty()) {
            return result;
        }

        Set<SourceType> extraSource = new LinkedHashSet<>();
        for (SourceType impl : sourceImpls) {
            collectFieldTypes(impl, extraSource);
        }

        SourceType firstSourceIface = sourceInterfaces.isEmpty() ? null : sourceInterfaces.get(0);
        ClassFileIndex.BinaryClass firstBinaryIface = binaryInterfaces.isEmpty() ? null : binaryInterfaces.get(0);
        SourceType firstSourceImpl = sourceImpls.isEmpty() ? null : sourceImpls.get(0);
        ClassFileIndex.BinaryClass firstBinaryImpl = binaryImpls.isEmpty() ? null : binaryImpls.get(0);

        result.group = firstNonNull(
                firstSourceIface == null ? null : groupOf(firstSourceIface.declaration),
                firstBinaryIface == null ? null : groupOf(firstBinaryIface),
                firstSourceImpl == null ? null : groupOf(firstSourceImpl.declaration),
                firstBinaryImpl == null ? null : groupOf(firstBinaryImpl));
        result.description = firstNonBlank(
                firstSourceIface == null ? null : docs.typeDoc(firstSourceIface.declaration),
                firstBinaryIface == null ? null : descriptionOf(firstBinaryIface),
                firstSourceImpl == null ? null : docs.typeDoc(firstSourceImpl.declaration),
                firstBinaryImpl == null ? null : descriptionOf(firstBinaryImpl));
        result.hidden = (firstSourceIface != null && hidden(firstSourceIface.declaration))
                || (firstBinaryIface != null && hidden(firstBinaryIface))
                || (firstSourceImpl != null && hidden(firstSourceImpl.declaration))
                || (firstBinaryImpl != null && hidden(firstBinaryImpl));
        result.deprecated = (firstSourceIface != null && deprecated(firstSourceIface.declaration))
                || (firstBinaryIface != null && deprecated(firstBinaryIface))
                || (firstSourceImpl != null && deprecated(firstSourceImpl.declaration))
                || (firstBinaryImpl != null && deprecated(firstBinaryImpl));

        // interface first, then implementations / business classes fill the gaps
        for (SourceType iface : sourceInterfaces) {
            collectMethods(iface, result, false);
        }
        for (ClassFileIndex.BinaryClass iface : binaryInterfaces) {
            collectBinaryMethods(iface, result, false);
        }
        for (SourceType impl : sourceImpls) {
            collectMethods(impl, result, true);
        }
        for (ClassFileIndex.BinaryClass impl : binaryImpls) {
            collectBinaryMethods(impl, result, true);
        }
        for (SourceType business : extraSource) {
            collectMethods(business, result, true);
        }
        return result;
    }

    private List<String> resolveServiceTypeFqns(ClassOrInterfaceDeclaration cd) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (AnnotationExpr a : AnnotationSupport.findAll(cd, "AppModuleWS", "AppFacadeWS",
                "net.thevpc.protos.core.infra.decorator.AppModuleWS",
                "net.thevpc.protos.core.infra.decorator.AppFacadeWS")) {
            for (String cn : AnnotationSupport.classNames(a, "value")) {
                String fqn = resolveFqn(cn, cd);
                if (fqn != null) {
                    all.add(fqn);
                }
            }
        }
        AnnotationExpr ts = AnnotationSupport.find(cd, "TypeScriptService",
                "net.thevpc.protos.core.infra.decorator.TypeScriptService");
        if (ts != null) {
            String name = AnnotationSupport.string(ts, "value", null);
            if (!ApiBuilder.isBlank(name)) {
                for (String candidate : new String[]{name, name + "Module", name + "Facade"}) {
                    String fqn = resolveFqn(candidate, cd);
                    if (fqn != null && isInterface(fqn)) {
                        all.add(fqn);
                    }
                }
            }
        }
        // @Autowired fields are the most reliable signal when no protos annotation is present
        for (FieldDeclaration fd : cd.getFields()) {
            boolean autowired = AnnotationSupport.has(fd, "Autowired",
                    "org.springframework.beans.factory.annotation.Autowired");
            for (VariableDeclarator v : fd.getVariables()) {
                JavaTypeRef t = index.resolveType(v.getType(), cd.findCompilationUnit().orElse(null), null);
                String fqn = t.fqn;
                SourceType st = index.byFqn(fqn);
                if (st == null) {
                    List<ClassFileIndex.BinaryClass> bySimple = binaries.bySimpleName(t.simpleName);
                    if (bySimple.size() == 1) {
                        fqn = bySimple.get(0).fqn;
                    }
                }
                String simple = st == null ? JavaTypeRef.simpleNameOf(fqn) : st.simpleName;
                if (specifiedTypeExists(fqn) && (autowired || (simple != null
                        && (simple.endsWith("Module") || simple.endsWith("Facade"))))) {
                    all.add(fqn);
                }
            }
        }
        return new ArrayList<>(all);
    }

    private boolean specifiedTypeExists(String fqn) {
        return index.byFqn(fqn) != null || binaries.byFqn(fqn) != null;
    }

    private boolean isInterface(String fqn) {
        SourceType st = index.byFqn(fqn);
        if (st != null) {
            return st.isInterface();
        }
        ClassFileIndex.BinaryClass bc = binaries.byFqn(fqn);
        return bc != null && bc.isInterface();
    }

    private String resolveFqn(String name, ClassOrInterfaceDeclaration cd) {
        SourceType st = index.resolveDeclaration(name, cd.findCompilationUnit().orElse(null));
        if (st != null) {
            return st.fqn;
        }
        List<SourceType> bySimple = index.bySimpleName(name);
        if (bySimple.size() == 1) {
            return bySimple.get(0).fqn;
        }
        ClassFileIndex.BinaryClass bc = binaries.byFqn(name);
        if (bc != null) {
            return bc.fqn;
        }
        List<ClassFileIndex.BinaryClass> bySimpleBin = binaries.bySimpleName(name);
        if (bySimpleBin.size() == 1) {
            return bySimpleBin.get(0).fqn;
        }
        return null;
    }

    private List<SourceType> findImplementations(String interfaceFqn) {
        List<SourceType> all = new ArrayList<>();
        for (SourceType st : index.types()) {
            if (!st.isClass()) {
                continue;
            }
            ClassOrInterfaceDeclaration cd = st.asClass();
            for (ClassOrInterfaceType t : cd.getImplementedTypes()) {
                String fqn = index.resolveName(t.getNameWithScope(), st.cu);
                if (interfaceFqn.equals(fqn)) {
                    all.add(st);
                    break;
                }
            }
        }
        return all;
    }

    private void collectFieldTypes(SourceType owner, Set<SourceType> out) {
        if (!owner.isClass()) {
            return;
        }
        for (FieldDeclaration fd : owner.asClass().getFields()) {
            if (!AnnotationSupport.has(fd, "Autowired",
                    "org.springframework.beans.factory.annotation.Autowired")) {
                continue;
            }
            for (VariableDeclarator v : fd.getVariables()) {
                JavaTypeRef t = index.resolveType(v.getType(), owner.cu, null);
                SourceType st = index.byFqn(t.fqn);
                if (st != null && st.isClass()) {
                    out.add(st);
                }
            }
        }
    }

    private void collectMethods(SourceType source, ServiceDoc out, boolean fillOnly) {
        for (MethodDeclaration m : methodsOf(source)) {
            if (m.isPrivate() || m.isStatic()) {
                continue;
            }
            MethodDocEntry key = new MethodDocEntry(toDoc(m, source));
            for (Parameter p : m.getParameters()) {
                key.paramTypeNames.add(p.getTypeAsString());
            }
            List<MethodDocEntry> list = out.byName.computeIfAbsent(m.getNameAsString(), k -> new ArrayList<>());
            MethodDocEntry existing = findSameSignature(list, key.paramTypeNames);
            if (existing == null) {
                list.add(key);
            } else if (fillOnly) {
                merge(existing.doc, key.doc);
            } else if (existing != null) {
                merge(key.doc, existing.doc);
                existing.doc.summary = key.doc.summary;
                existing.doc.description = key.doc.description;
                existing.doc.returnDescription = key.doc.returnDescription;
                existing.doc.group = key.doc.group;
                existing.doc.hidden = key.doc.hidden;
                existing.doc.deprecated = key.doc.deprecated;
            }
        }
    }

    private List<MethodDeclaration> methodsOf(SourceType source) {
        if (source.declaration instanceof ClassOrInterfaceDeclaration) {
            return ((ClassOrInterfaceDeclaration) source.declaration).getMethods();
        }
        return new ArrayList<>();
    }

    private MethodDocEntry findSameSignature(List<MethodDocEntry> list, List<String> types) {
        for (MethodDocEntry e : list) {
            if (e.paramTypeNames.equals(types)) {
                return e;
            }
        }
        return null;
    }

    private void merge(MethodDoc target, MethodDoc source) {
        target.summary = firstNonBlank(target.summary, source.summary);
        target.description = firstNonBlank(target.description, source.description);
        target.returnDescription = firstNonBlank(target.returnDescription, source.returnDescription);
        target.group = firstNonBlank(target.group, source.group);
        target.hidden = target.hidden || source.hidden;
        target.deprecated = target.deprecated || source.deprecated;
        for (Map.Entry<String, String> e : source.params.entrySet()) {
            target.params.putIfAbsent(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, String> e : source.paramExamples.entrySet()) {
            target.paramExamples.putIfAbsent(e.getKey(), e.getValue());
        }
    }

    private void collectBinaryMethods(ClassFileIndex.BinaryClass source, ServiceDoc out, boolean fillOnly) {
        for (ClassFileIndex.BinaryMethod m : source.methods) {
            if (m.isStatic()) {
                continue;
            }
            MethodDocEntry key = new MethodDocEntry(toBinaryDoc(m));
            for (String t : m.paramTypeFqns) {
                key.paramTypeNames.add(JavaTypeRef.simpleNameOf(t));
            }
            List<MethodDocEntry> list = out.byName.computeIfAbsent(m.name, k -> new ArrayList<>());
            MethodDocEntry existing = findSameSignature(list, key.paramTypeNames);
            if (existing == null) {
                list.add(key);
            } else if (fillOnly) {
                merge(existing.doc, key.doc);
            } else {
                merge(key.doc, existing.doc);
                existing.doc.summary = key.doc.summary;
                existing.doc.description = key.doc.description;
                existing.doc.returnDescription = key.doc.returnDescription;
                existing.doc.group = key.doc.group;
                existing.doc.hidden = key.doc.hidden;
                existing.doc.deprecated = key.doc.deprecated;
            }
        }
    }

    private MethodDoc toBinaryDoc(ClassFileIndex.BinaryMethod m) {
        MethodDoc d = new MethodDoc();
        ClassFileIndex.AnnotationData doc = m.annotation("NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
        if (doc != null) {
            d.summary = doc.getString("summary");
            d.description = doc.getString("description");
        }
        ClassFileIndex.AnnotationData op = m.annotation("Operation", "io.swagger.v3.oas.annotations.Operation");
        if (op != null) {
            if (d.summary == null) {
                d.summary = op.getString("summary");
            }
            if (d.description == null) {
                d.description = op.getString("description");
            }
        }
        ClassFileIndex.AnnotationData apiOp = m.annotation("ApiOperation", "io.swagger.annotations.ApiOperation");
        if (apiOp != null) {
            if (d.summary == null) {
                d.summary = apiOp.getString("value");
            }
            if (d.description == null) {
                d.description = apiOp.getString("notes");
            }
        }
        d.group = groupOf(m);
        d.hidden = hidden(m);
        d.deprecated = deprecated(m);
        for (int i = 0; i < m.paramNames.size(); i++) {
            String name = m.paramNames.get(i);
            d.paramNames.add(name);
            ClassFileIndex.AnnotationData p = m.parameterAnnotation(i,
                    "NoApiParam", "net.thevpc.noapi.annotations.NoApiParam");
            if (p != null) {
                String desc = p.getString("description");
                if (desc != null && !desc.isEmpty()) {
                    d.params.put(name, desc);
                }
                String example = p.getString("example");
                if (example != null && !example.isEmpty()) {
                    d.paramExamples.put(name, example);
                }
            }
            ClassFileIndex.AnnotationData ex = m.parameterAnnotation(i,
                    "NoApiExample", "net.thevpc.noapi.annotations.NoApiExample");
            if (ex != null) {
                String example = ex.getString("value");
                if (example != null && !example.isEmpty()) {
                    d.paramExamples.put(name, example);
                }
            }
            ClassFileIndex.AnnotationData swagger = m.parameterAnnotation(i,
                    "Parameter", "io.swagger.v3.oas.annotations.Parameter");
            if (swagger != null) {
                String desc = swagger.getString("description");
                if (desc != null && !desc.isEmpty()) {
                    d.params.putIfAbsent(name, desc);
                }
                String example = swagger.getString("example");
                if (example != null && !example.isEmpty()) {
                    d.paramExamples.putIfAbsent(name, example);
                }
            }
        }
        return d;
    }

    private String groupOf(ClassFileIndex.BinaryClass c) {
        return groupOfAnnotations(c.annotations);
    }

    private String groupOf(ClassFileIndex.BinaryMethod m) {
        return groupOfAnnotations(m.annotations);
    }

    private String groupOfAnnotations(List<ClassFileIndex.AnnotationData> annotations) {
        for (ClassFileIndex.AnnotationData a : annotations) {
            if (a.matches("NoApiGroup", "net.thevpc.noapi.annotations.NoApiGroup")) {
                String s = a.getString("value");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
        }
        for (ClassFileIndex.AnnotationData a : annotations) {
            if (a.matches("Tag", "io.swagger.v3.oas.annotations.tags.Tag")) {
                String s = a.getString("name");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
            if (a.matches("Operation", "io.swagger.v3.oas.annotations.Operation")) {
                List<String> tags = a.getStrings("tags");
                if (!tags.isEmpty()) {
                    return tags.get(0);
                }
            }
            if (a.matches("Api", "io.swagger.annotations.Api")) {
                List<String> tags = a.getStrings("tags");
                if (!tags.isEmpty()) {
                    return tags.get(0);
                }
            }
        }
        return null;
    }

    private String descriptionOf(ClassFileIndex.BinaryClass c) {
        for (ClassFileIndex.AnnotationData a : c.annotations) {
            if (a.matches("NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc")) {
                String s = a.getString("description");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
            if (a.matches("Tag", "io.swagger.v3.oas.annotations.tags.Tag")) {
                String s = a.getString("description");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
            if (a.matches("Api", "io.swagger.annotations.Api")) {
                String s = a.getString("description");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
            if (a.matches("Schema", "io.swagger.v3.oas.annotations.media.Schema")) {
                String s = a.getString("description");
                if (!ApiBuilder.isBlank(s)) {
                    return s;
                }
            }
        }
        return null;
    }

    private boolean hidden(ClassFileIndex.BinaryClass c) {
        return hiddenAnnotations(c.annotations);
    }

    private boolean hidden(ClassFileIndex.BinaryMethod m) {
        return hiddenAnnotations(m.annotations);
    }

    private boolean hiddenAnnotations(List<ClassFileIndex.AnnotationData> annotations) {
        for (ClassFileIndex.AnnotationData a : annotations) {
            if (a.matches("NoApiIgnore", "net.thevpc.noapi.annotations.NoApiIgnore",
                    "Hidden", "io.swagger.v3.oas.annotations.Hidden",
                    "ApiIgnore", "io.swagger.annotations.ApiIgnore",
                    "TypeScriptIgnore", "net.thevpc.protos.core.infra.decorator.TypeScriptIgnore",
                    "GeneratorDiscard", "net.thevpc.protos.core.infra.decorator.GeneratorDiscard")) {
                return true;
            }
            if (a.matches("NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc")
                    && Boolean.TRUE.equals(a.getBoolean("hidden"))) {
                return true;
            }
        }
        return false;
    }

    private boolean deprecated(ClassFileIndex.BinaryClass c) {
        return deprecatedAnnotations(c.annotations);
    }

    private boolean deprecated(ClassFileIndex.BinaryMethod m) {
        return deprecatedAnnotations(m.annotations);
    }

    private boolean deprecatedAnnotations(List<ClassFileIndex.AnnotationData> annotations) {
        for (ClassFileIndex.AnnotationData a : annotations) {
            if (a.matches("Deprecated", "java.lang.Deprecated")) {
                return true;
            }
        }
        return false;
    }

    private MethodDoc toDoc(MethodDeclaration m, SourceType source) {
        MethodDoc d = new MethodDoc();
        DocResolver.DocInfo info = docs.methodDoc(m);
        d.summary = info.summary;
        d.description = info.description;
        d.returnDescription = info.returnDescription;
        d.params.putAll(info.params);
        for (Parameter p : m.getParameters()) {
            d.paramNames.add(p.getNameAsString());
            String example = paramExample(p);
            if (example != null) {
                d.paramExamples.put(p.getNameAsString(), example);
            }
        }
        d.group = methodGroup(m);
        d.hidden = hidden(m);
        d.deprecated = deprecated(m);
        return d;
    }

    private String paramExample(Parameter p) {
        AnnotationExpr noapi = AnnotationSupport.find(p, "NoApiExample", "net.thevpc.noapi.annotations.NoApiExample");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr noapiParam = AnnotationSupport.find(p, "NoApiParam", "net.thevpc.noapi.annotations.NoApiParam");
        if (noapiParam != null) {
            String s = AnnotationSupport.string(noapiParam, "example", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr parameter = AnnotationSupport.find(p, "Parameter", "io.swagger.v3.oas.annotations.Parameter");
        if (parameter != null) {
            String s = AnnotationSupport.expressionString(AnnotationSupport.member(parameter, "example"));
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr apiParam = AnnotationSupport.find(p, "ApiParam", "io.swagger.annotations.ApiParam");
        if (apiParam != null) {
            String s = AnnotationSupport.string(apiParam, "example", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        return null;
    }

    private String groupOf(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        AnnotationExpr noapi = AnnotationSupport.find(node, "NoApiGroup", "net.thevpc.noapi.annotations.NoApiGroup");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr tag = AnnotationSupport.find(node, "Tag", "io.swagger.v3.oas.annotations.tags.Tag");
        if (tag != null) {
            String s = AnnotationSupport.string(tag, "name", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr api = AnnotationSupport.find(node, "Api", "io.swagger.annotations.Api");
        if (api != null) {
            List<String> tags = AnnotationSupport.strings(api, "tags");
            if (!tags.isEmpty()) {
                return tags.get(0);
            }
        }
        return null;
    }

    private String methodGroup(MethodDeclaration m) {
        AnnotationExpr noapi = AnnotationSupport.find(m, "NoApiGroup", "net.thevpc.noapi.annotations.NoApiGroup");
        if (noapi != null) {
            String s = AnnotationSupport.string(noapi, "value", null);
            if (!ApiBuilder.isBlank(s)) {
                return s;
            }
        }
        AnnotationExpr op = AnnotationSupport.find(m, "Operation", "io.swagger.v3.oas.annotations.Operation");
        if (op != null) {
            List<String> tags = AnnotationSupport.strings(op, "tags");
            if (!tags.isEmpty()) {
                return tags.get(0);
            }
        }
        return null;
    }

    private boolean hidden(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        if (AnnotationSupport.has(node, "NoApiIgnore", "net.thevpc.noapi.annotations.NoApiIgnore",
                "Hidden", "io.swagger.v3.oas.annotations.Hidden",
                "ApiIgnore", "io.swagger.annotations.ApiIgnore",
                "TypeScriptIgnore", "net.thevpc.protos.core.infra.decorator.TypeScriptIgnore",
                "GeneratorDiscard", "net.thevpc.protos.core.infra.decorator.GeneratorDiscard")) {
            return true;
        }
        AnnotationExpr doc = AnnotationSupport.find(node, "NoApiDoc", "net.thevpc.noapi.annotations.NoApiDoc");
        return doc != null && Boolean.TRUE.equals(AnnotationSupport.bool(doc, "hidden", false));
    }

    private boolean deprecated(com.github.javaparser.ast.nodeTypes.NodeWithAnnotations<?> node) {
        return AnnotationSupport.has(node, "Deprecated", "java.lang.Deprecated");
    }

    private static String firstNonBlank(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null && !v.trim().isEmpty()) {
                    return v;
                }
            }
        }
        return null;
    }

    private static String firstNonNull(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }
}
