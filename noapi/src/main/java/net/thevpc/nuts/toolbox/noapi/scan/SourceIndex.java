package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.*;
import com.github.javaparser.ast.type.*;
import net.thevpc.nuts.io.NPath;

import java.util.*;

/**
 * A lightweight source model: every {@code .java} file under the configured roots is parsed with
 * JavaParser and indexed by fully qualified name and by simple name. It is intentionally not a full
 * symbol solver: it resolves imports, same-package types and {@code java.lang}, which is enough for
 * Spring controllers and DTOs while keeping the scanner independent from the project classpath.
 */
public class SourceIndex {

    public static class SourceType {
        public final CompilationUnit cu;
        public final TypeDeclaration<?> declaration;
        public final String fqn;
        public final String simpleName;
        public final String packageName;
        public final String file;

        SourceType(CompilationUnit cu, TypeDeclaration<?> declaration, String fqn, String packageName, String file) {
            this.cu = cu;
            this.declaration = declaration;
            this.fqn = fqn;
            this.simpleName = declaration.getNameAsString();
            this.packageName = packageName;
            this.file = file;
        }

        public boolean isClass() {
            return declaration instanceof ClassOrInterfaceDeclaration
                    && !((ClassOrInterfaceDeclaration) declaration).isInterface();
        }

        public boolean isInterface() {
            return declaration instanceof ClassOrInterfaceDeclaration
                    && ((ClassOrInterfaceDeclaration) declaration).isInterface();
        }

        public boolean isEnum() {
            return declaration instanceof EnumDeclaration;
        }

        public boolean isRecord() {
            return declaration instanceof RecordDeclaration;
        }

        public ClassOrInterfaceDeclaration asClass() {
            return declaration instanceof ClassOrInterfaceDeclaration
                    ? (ClassOrInterfaceDeclaration) declaration : null;
        }

        public EnumDeclaration asEnum() {
            return declaration instanceof EnumDeclaration ? (EnumDeclaration) declaration : null;
        }

        public RecordDeclaration asRecord() {
            return declaration instanceof RecordDeclaration ? (RecordDeclaration) declaration : null;
        }

        @Override
        public String toString() {
            return fqn + " (" + file + ")";
        }
    }

    private final List<SourceType> types = new ArrayList<>();
    private final Map<String, SourceType> byFqn = new LinkedHashMap<>();
    private final Map<String, List<SourceType>> bySimpleName = new LinkedHashMap<>();
    private final Set<String> seenFiles = new LinkedHashSet<>();
    private final JavaParser parser;
    private final ScanDiagnostics diagnostics;

    public SourceIndex(ScanDiagnostics diagnostics) {
        this.diagnostics = diagnostics;
        ParserConfiguration cfg = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_25)
                .setAttributeComments(true);
        this.parser = new JavaParser(cfg);
    }

    public void addRoot(NPath root) {
        if (root == null || !root.exists()) {
            diagnostics.warn(null, "source root not found: " + root);
            return;
        }
        if (root.isRegularFile()) {
            if (root.name().endsWith(".java")) {
                addFile(root);
            } else if (root.name().endsWith(".jar")) {
                addJar(root);
            }
            return;
        }
        for (NPath p : root.walk().filter(x -> x.isRegularFile() && x.name().endsWith(".java")).toList()) {
            if (isExcludedSource(p)) {
                continue;
            }
            addFile(p);
        }
    }

    public void addSourceText(String fileName, String text) {
        parse(fileName, text);
    }

    private boolean isExcludedSource(NPath p) {
        String s = p.toString().replace('\\', '/');
        return s.contains("/src/test/")
                || s.contains("/target/")
                || s.contains("/build/")
                || s.contains("/.git/")
                || s.contains("/node_modules/")
                || p.name().equals("module-info.java")
                || p.name().equals("package-info.java");
    }

    /**
     * Sources jars are parsed like a source folder. A binary jar that carries no sources is not
     * parsed here; use a sources jar or a Kodor sidecar for those.
     */
    private void addJar(NPath jar) {
        java.io.File f = jar.toFile().orNull();
        if (f == null || !f.isFile()) {
            diagnostics.warn(jar.toString(), "not a readable jar");
            return;
        }
        int sources = 0;
        try (java.util.jar.JarFile jf = new java.util.jar.JarFile(f)) {
            java.util.Enumeration<java.util.jar.JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                java.util.jar.JarEntry entry = en.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".java")) {
                    continue;
                }
                if (name.equals("module-info.java") || name.endsWith("/module-info.java")
                        || name.equals("package-info.java") || name.endsWith("/package-info.java")
                        || name.contains("/src/test/")) {
                    continue;
                }
                String key = jar.normalize().toAbsolute() + "/" + name;
                if (!seenFiles.add(key)) {
                    continue;
                }
                try (java.io.InputStream in = jf.getInputStream(entry)) {
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                    parse(key, new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                    sources++;
                } catch (RuntimeException | java.io.IOException ex) {
                    diagnostics.error(key, "cannot read jar entry: " + ex.getMessage());
                }
            }
        } catch (java.io.IOException ex) {
            diagnostics.error(jar.toString(), "cannot open jar: " + ex.getMessage());
            return;
        }
        if (sources == 0) {
            diagnostics.warn(jar.toString(), "binary jar has no sources; provide a sources jar or a Kodor sidecar");
        }
    }

    private void addFile(NPath p) {
        String key = p.normalize().toAbsolute().toString();
        if (!seenFiles.add(key)) {
            return;
        }
        try {
            parse(p.toString(), p.readString());
        } catch (RuntimeException ex) {
            diagnostics.error(p.toString(), "cannot read source: " + ex.getMessage());
        }
    }

    private void parse(String fileName, String text) {
        ParseResult<CompilationUnit> result;
        try {
            result = parser.parse(text);
        } catch (RuntimeException ex) {
            diagnostics.error(fileName, "cannot parse source: " + ex.getMessage());
            return;
        }
        if (!result.isSuccessful() || !result.getResult().isPresent()) {
            StringBuilder sb = new StringBuilder();
            for (com.github.javaparser.Problem p : result.getProblems()) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(p.getMessage());
            }
            diagnostics.error(fileName, "cannot parse source: " + sb);
            return;
        }
        CompilationUnit cu = result.getResult().get();
        String pkg = cu.getPackageDeclaration().map(x -> x.getNameAsString()).orElse("");
        for (TypeDeclaration<?> t : cu.getTypes()) {
            collectType(cu, t, pkg, pkg, fileName);
        }
    }

    private void collectType(CompilationUnit cu, TypeDeclaration<?> t, String pkg, String prefix, String file) {
        String fqn = prefix.isEmpty() ? t.getNameAsString() : prefix + "." + t.getNameAsString();
        SourceType st = new SourceType(cu, t, fqn, pkg, file);
        if (!byFqn.containsKey(fqn)) {
            types.add(st);
            byFqn.put(fqn, st);
            bySimpleName.computeIfAbsent(t.getNameAsString(), k -> new ArrayList<>()).add(st);
        }
        NodeList<BodyDeclaration<?>> members = t.getMembers();
        for (BodyDeclaration<?> m : members) {
            if (m instanceof TypeDeclaration) {
                collectType(cu, (TypeDeclaration<?>) m, pkg, fqn, file);
            }
        }
    }

    public List<SourceType> types() {
        return Collections.unmodifiableList(types);
    }

    public SourceType byFqn(String fqn) {
        return fqn == null ? null : byFqn.get(fqn);
    }

    public List<SourceType> bySimpleName(String simpleName) {
        List<SourceType> list = bySimpleName.get(simpleName);
        return list == null ? Collections.emptyList() : Collections.unmodifiableList(list);
    }

    public SourceType resolveDeclaration(String name, CompilationUnit cu) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        SourceType direct = byFqn.get(name);
        if (direct != null) {
            return direct;
        }
        if (name.indexOf('.') < 0) {
            SourceType samePackage = byFqn.get(packageOf(cu) + (packageOf(cu).isEmpty() ? "" : ".") + name);
            if (samePackage != null) {
                return samePackage;
            }
            for (ImportDeclaration imp : cu.getImports()) {
                if (!imp.isAsterisk() && imp.getName().getIdentifier().equals(name)) {
                    SourceType t = byFqn.get(imp.getNameAsString());
                    if (t != null) {
                        return t;
                    }
                }
            }
            SourceType jl = byFqn.get("java.lang." + name);
            if (jl != null) {
                return jl;
            }
            for (ImportDeclaration imp : cu.getImports()) {
                if (imp.isAsterisk() && !imp.isStatic()) {
                    SourceType t = byFqn.get(imp.getNameAsString() + "." + name);
                    if (t != null) {
                        return t;
                    }
                }
            }
            List<SourceType> simple = bySimpleName(name);
            if (simple.size() == 1) {
                return simple.get(0);
            }
            return null;
        }
        // dotted name: try explicit import of the first segment and nested lookup
        int dot = name.indexOf('.');
        String head = name.substring(0, dot);
        String tail = name.substring(dot + 1);
        SourceType headType = resolveDeclaration(head, cu);
        if (headType != null) {
            SourceType nested = byFqn.get(headType.fqn + "." + tail);
            if (nested != null) {
                return nested;
            }
        }
        for (ImportDeclaration imp : cu.getImports()) {
            if (!imp.isAsterisk()) {
                String imported = imp.getNameAsString();
                if (imported.endsWith("." + head)) {
                    SourceType t = byFqn.get(imported + "." + tail);
                    if (t != null) {
                        return t;
                    }
                }
            }
        }
        return byFqn.get(name);
    }

    private static String packageOf(CompilationUnit cu) {
        return cu.getPackageDeclaration().map(x -> x.getNameAsString()).orElse("");
    }

    public String resolveName(String name, CompilationUnit cu) {
        SourceType t = resolveDeclaration(name, cu);
        return t == null ? name : t.fqn;
    }

    public JavaTypeRef resolveType(Type type, CompilationUnit cu, Map<String, JavaTypeRef> typeVars) {
        return resolveType(type, cu, typeVars, 0);
    }

    private JavaTypeRef resolveType(Type type, CompilationUnit cu, Map<String, JavaTypeRef> typeVars, int dims) {
        if (type == null) {
            return JavaTypeRef.of("java.lang.Object");
        }
        if (type instanceof ArrayType) {
            return resolveType(((ArrayType) type).getComponentType(), cu, typeVars, dims + 1);
        }
        if (type instanceof PrimitiveType) {
            JavaTypeRef r = JavaTypeRef.of(((PrimitiveType) type).asString());
            r.primitive = true;
            r.arrayDimensions = dims;
            r.array = dims > 0;
            return r;
        }
        if (type instanceof VoidType) {
            JavaTypeRef r = JavaTypeRef.of("void");
            r.arrayDimensions = dims;
            r.array = dims > 0;
            return r;
        }
        if (type instanceof WildcardType) {
            WildcardType w = (WildcardType) type;
            Type bound = w.getExtendedType().orElse(null);
            if (bound == null) {
                bound = w.getSuperType().orElse(null);
            }
            JavaTypeRef r = bound == null ? JavaTypeRef.of("java.lang.Object") : resolveType(bound, cu, typeVars, 0);
            r.arrayDimensions += dims;
            r.array = r.arrayDimensions > 0;
            return r;
        }
        if (type instanceof ClassOrInterfaceType) {
            ClassOrInterfaceType c = (ClassOrInterfaceType) type;
            String name = c.getNameWithScope();
            JavaTypeRef var = typeVars == null ? null : typeVars.get(name);
            if (var != null) {
                JavaTypeRef r = copy(var);
                r.arrayDimensions += dims;
                r.array = r.arrayDimensions > 0;
                return r;
            }
            JavaTypeRef r = new JavaTypeRef();
            r.fqn = resolveName(name, cu);
            r.simpleName = JavaTypeRef.simpleNameOf(r.fqn);
            if (typeVars != null && typeVars.containsKey(r.simpleName)) {
                JavaTypeRef v = copy(typeVars.get(r.simpleName));
                v.arrayDimensions += dims;
                v.array = v.arrayDimensions > 0;
                return v;
            }
            for (Type arg : c.getTypeArguments().orElse(new NodeList<>())) {
                r.arguments.add(resolveType(arg, cu, typeVars, 0));
            }
            r.arrayDimensions = dims;
            r.array = dims > 0;
            return r;
        }
        JavaTypeRef r = JavaTypeRef.of("java.lang.Object");
        r.arrayDimensions = dims;
        r.array = dims > 0;
        return r;
    }

    public static JavaTypeRef copy(JavaTypeRef src) {
        JavaTypeRef r = new JavaTypeRef();
        r.fqn = src.fqn;
        r.simpleName = src.simpleName;
        r.primitive = src.primitive;
        r.array = src.array;
        r.arrayDimensions = src.arrayDimensions;
        r.typeVariable = src.typeVariable;
        r.typeVariableName = src.typeVariableName;
        for (JavaTypeRef a : src.arguments) {
            r.arguments.add(copy(a));
        }
        return r;
    }

    /**
     * Build the type-variable map for a declaration, binding its formal parameters to the given
     * actual arguments (raw references bind to Object).
     */
    public Map<String, JavaTypeRef> typeVariables(SourceType st, List<JavaTypeRef> actualArgs) {
        Map<String, JavaTypeRef> map = new LinkedHashMap<>();
        if (st == null) {
            return map;
        }
        NodeList<TypeParameter> params;
        if (st.declaration instanceof ClassOrInterfaceDeclaration) {
            params = ((ClassOrInterfaceDeclaration) st.declaration).getTypeParameters();
        } else if (st.declaration instanceof RecordDeclaration) {
            params = ((RecordDeclaration) st.declaration).getTypeParameters();
        } else {
            params = new NodeList<>();
        }
        for (int i = 0; i < params.size(); i++) {
            TypeParameter tp = params.get(i);
            JavaTypeRef actual = actualArgs != null && i < actualArgs.size()
                    ? actualArgs.get(i) : null;
            if (actual == null || (actual.typeVariable && actual.typeVariableName != null)) {
                actual = JavaTypeRef.of("java.lang.Object");
            }
            map.put(tp.getNameAsString(), actual);
        }
        return map;
    }
}
