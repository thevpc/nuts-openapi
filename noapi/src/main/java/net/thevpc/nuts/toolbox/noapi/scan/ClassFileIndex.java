package net.thevpc.nuts.toolbox.noapi.scan;

import net.thevpc.nuts.io.NPath;
import org.objectweb.asm.*;

import java.util.*;

/**
 * A small binary-class index used for service jars. It reads annotations and method signatures
 * with ASM; Javadoc is not available in class files, so binary service docs come from the
 * {@code @NoApi*} annotations only (plus any Swagger annotations that happen to be present).
 */
public class ClassFileIndex {

    public static class AnnotationData {
        public final String type;
        public final Map<String, Object> values = new LinkedHashMap<>();

        AnnotationData(String type) {
            this.type = type;
        }

        public String getString(String key) {
            Object v = values.get(key);
            if (v == null) {
                return null;
            }
            if (v instanceof String) {
                return (String) v;
            }
            if (v instanceof Type) {
                return ((Type) v).getClassName();
            }
            if (v instanceof List) {
                List<?> list = (List<?>) v;
                return list.isEmpty() ? null : String.valueOf(list.get(0));
            }
            return String.valueOf(v);
        }

        public Boolean getBoolean(String key) {
            Object v = values.get(key);
            if (v instanceof Boolean) {
                return (Boolean) v;
            }
            if (v instanceof String) {
                if ("true".equalsIgnoreCase((String) v)) {
                    return true;
                }
                if ("false".equalsIgnoreCase((String) v)) {
                    return false;
                }
            }
            return null;
        }

        public List<String> getStrings(String key) {
            Object v = values.get(key);
            List<String> out = new ArrayList<>();
            if (v instanceof String) {
                out.add((String) v);
            } else if (v instanceof Type) {
                out.add(((Type) v).getClassName());
            } else if (v instanceof List) {
                for (Object o : (List<?>) v) {
                    if (o != null) {
                        out.add(o instanceof Type ? ((Type) o).getClassName() : String.valueOf(o));
                    }
                }
            }
            return out;
        }

        public boolean matches(String... names) {
            if (names != null) {
                String simple = simpleName(type);
                for (String n : names) {
                    if (n != null && (n.equals(type) || n.equals(simple))) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    public static class BinaryMethod {
        public final String name;
        public final String descriptor;
        public final int access;
        public final List<String> paramTypeFqns = new ArrayList<>();
        public final List<String> paramNames = new ArrayList<>();
        public final List<AnnotationData> annotations = new ArrayList<>();
        public final Map<Integer, List<AnnotationData>> parameterAnnotations = new LinkedHashMap<>();
        public String returnTypeFqn;

        BinaryMethod(String name, String descriptor, int access) {
            this.name = name;
            this.descriptor = descriptor;
            this.access = access;
        }

        public boolean isPublic() {
            return (access & Opcodes.ACC_PUBLIC) != 0;
        }

        public boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        public AnnotationData annotation(String... names) {
            for (AnnotationData a : annotations) {
                if (a.matches(names)) {
                    return a;
                }
            }
            return null;
        }

        public List<AnnotationData> parameterAnnotations(int index) {
            List<AnnotationData> l = parameterAnnotations.get(index);
            return l == null ? Collections.emptyList() : l;
        }

        public AnnotationData parameterAnnotation(int index, String... names) {
            for (AnnotationData a : parameterAnnotations(index)) {
                if (a.matches(names)) {
                    return a;
                }
            }
            return null;
        }
    }

    public static class BinaryClass {
        public final String fqn;
        public final String simpleName;
        public String superFqn;
        public final List<String> interfaces = new ArrayList<>();
        public final List<AnnotationData> annotations = new ArrayList<>();
        public final List<BinaryMethod> methods = new ArrayList<>();

        BinaryClass(String fqn) {
            this.fqn = fqn;
            this.simpleName = simpleName(fqn);
        }

        public AnnotationData annotation(String... names) {
            for (AnnotationData a : annotations) {
                if (a.matches(names)) {
                    return a;
                }
            }
            return null;
        }

        public boolean isInterface() {
            return (flags & Opcodes.ACC_INTERFACE) != 0;
        }

        int flags;
    }

    private final Map<String, BinaryClass> byFqn = new LinkedHashMap<>();
    private final Map<String, List<BinaryClass>> bySimpleName = new LinkedHashMap<>();
    private final Set<String> seen = new LinkedHashSet<>();
    private final ScanDiagnostics diagnostics;

    public ClassFileIndex(ScanDiagnostics diagnostics) {
        this.diagnostics = diagnostics;
    }

    public void addRoots(Collection<String> roots) {
        for (String root : roots) {
            addRoot(NPath.of(root));
        }
    }

    public void addRoot(NPath root) {
        if (root == null || !root.exists()) {
            return;
        }
        if (root.isRegularFile()) {
            String n = root.name();
            if (n.endsWith(".jar")) {
                addJar(root);
            } else if (n.endsWith(".class")) {
                addClassFile(root);
            }
            return;
        }
        String name = root.name();
        if (name.equals("classes") || root.toString().replace('\\', '/').contains("/classes")) {
            for (NPath p : root.walk().filter(x -> x.isRegularFile() && x.name().endsWith(".class")).toList()) {
                addClassFile(p);
            }
        }
    }

    private void addJar(NPath jar) {
        java.io.File f = jar.toFile().orNull();
        if (f == null || !f.isFile()) {
            return;
        }
        try (java.util.jar.JarFile jf = new java.util.jar.JarFile(f)) {
            java.util.Enumeration<java.util.jar.JarEntry> en = jf.entries();
            while (en.hasMoreElements()) {
                java.util.jar.JarEntry entry = en.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.endsWith("module-info.class")
                        || name.startsWith("META-INF/versions/")) {
                    continue;
                }
                String key = jar.normalize().toAbsolute() + "!/" + name;
                if (!seen.add(key)) {
                    continue;
                }
                try (java.io.InputStream in = jf.getInputStream(entry)) {
                    readClass(in, key);
                } catch (java.io.IOException ex) {
                    diagnostics.warn(key, "cannot read class entry: " + ex.getMessage());
                }
            }
        } catch (java.io.IOException ex) {
            diagnostics.warn(jar.toString(), "cannot open jar: " + ex.getMessage());
        }
    }

    private void addClassFile(NPath p) {
        String key = p.normalize().toAbsolute().toString();
        if (!seen.add(key)) {
            return;
        }
        try (java.io.InputStream in = p.getInputStream()) {
            readClass(in, key);
        } catch (java.io.IOException ex) {
            diagnostics.warn(key, "cannot read class file: " + ex.getMessage());
        }
    }

    private void readClass(java.io.InputStream in, String file) throws java.io.IOException {
        try {
            ClassReader cr = new ClassReader(in);
            ClassVisitor cv = new ClassVisitor(Opcodes.ASM9) {
                private BinaryClass current;

                @Override
                public void visit(int version, int access, String name, String signature,
                                  String superName, String[] interfaces) {
                    current = new BinaryClass(name.replace('/', '.'));
                    current.flags = access;
                    if (superName != null) {
                        current.superFqn = superName.replace('/', '.');
                    }
                    if (interfaces != null) {
                        for (String i : interfaces) {
                            current.interfaces.add(i.replace('/', '.'));
                        }
                    }
                }

                @Override
                public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    AnnotationData a = new AnnotationData(typeName(descriptor));
                    current.annotations.add(a);
                    return annotationVisitor(a);
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    if ((access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) == 0
                            || (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE)) != 0
                            || name.equals("<init>") || name.equals("<clinit>")) {
                        return null;
                    }
                    BinaryMethod m = new BinaryMethod(name, descriptor, access);
                    Type[] args = Type.getArgumentTypes(descriptor);
                    for (Type arg : args) {
                        m.paramTypeFqns.add(arg.getClassName());
                        m.paramNames.add(null);
                    }
                    m.returnTypeFqn = Type.getReturnType(descriptor).getClassName();
                    current.methods.add(m);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitParameter(String paramName, int access) {
                            int i = m.paramNames.indexOf(null);
                            if (i >= 0) {
                                m.paramNames.set(i, paramName);
                            }
                        }

                        @Override
                        public AnnotationVisitor visitAnnotation(String d, boolean visible) {
                            AnnotationData a = new AnnotationData(typeName(d));
                            m.annotations.add(a);
                            return annotationVisitor(a);
                        }

                        @Override
                        public AnnotationVisitor visitParameterAnnotation(int parameter, String d, boolean visible) {
                            AnnotationData a = new AnnotationData(typeName(d));
                            m.parameterAnnotations.computeIfAbsent(parameter, k -> new ArrayList<>()).add(a);
                            return annotationVisitor(a);
                        }
                    };
                }

                @Override
                public void visitEnd() {
                    if (current != null) {
                        for (int i = 0; i < current.methods.size(); i++) {
                            BinaryMethod m = current.methods.get(i);
                            for (int j = 0; j < m.paramNames.size(); j++) {
                                if (m.paramNames.get(j) == null) {
                                    m.paramNames.set(j, "arg" + j);
                                }
                            }
                        }
                        BinaryClass old = byFqn.get(current.fqn);
                        if (old == null) {
                            byFqn.put(current.fqn, current);
                            bySimpleName.computeIfAbsent(current.simpleName, k -> new ArrayList<>()).add(current);
                        }
                    }
                }
            };
            cr.accept(cv, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException ex) {
            diagnostics.warn(file, "cannot parse class file: " + ex.getMessage());
        }
    }

    private AnnotationVisitor annotationVisitor(AnnotationData a) {
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override
            public void visit(String name, Object value) {
                a.values.put(name, value instanceof Type ? ((Type) value).getClassName() : value);
            }

            @Override
            public void visitEnum(String name, String descriptor, String value) {
                a.values.put(name, value);
            }

            @Override
            public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                AnnotationData nested = new AnnotationData(typeName(descriptor));
                a.values.put(name, nested);
                return annotationVisitor(nested);
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                List<Object> list = new ArrayList<>();
                a.values.put(name, list);
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String n, Object value) {
                        list.add(value instanceof Type ? ((Type) value).getClassName() : value);
                    }

                    @Override
                    public void visitEnum(String n, String descriptor, String value) {
                        list.add(value);
                    }
                };
            }
        };
    }

    private static String typeName(String descriptor) {
        return Type.getType(descriptor).getClassName();
    }

    private static String simpleName(String fqn) {
        int i = fqn.lastIndexOf('.');
        String s = i < 0 ? fqn : fqn.substring(i + 1);
        int d = s.lastIndexOf('$');
        return d < 0 ? s : s.substring(d + 1);
    }

    public BinaryClass byFqn(String fqn) {
        return fqn == null ? null : byFqn.get(fqn);
    }

    public List<BinaryClass> bySimpleName(String name) {
        List<BinaryClass> l = bySimpleName.get(name);
        return l == null ? Collections.emptyList() : Collections.unmodifiableList(l);
    }

    public Collection<BinaryClass> classes() {
        return Collections.unmodifiableCollection(byFqn.values());
    }

    public List<BinaryClass> findImplementations(String interfaceFqn) {
        List<BinaryClass> all = new ArrayList<>();
        for (BinaryClass c : byFqn.values()) {
            if (!c.isInterface() && c.interfaces.contains(interfaceFqn)) {
                all.add(c);
            }
        }
        return all;
    }
}
