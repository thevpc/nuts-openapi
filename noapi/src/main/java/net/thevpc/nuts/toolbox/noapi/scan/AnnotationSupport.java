package net.thevpc.nuts.toolbox.noapi.scan;

import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.*;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;

import java.util.ArrayList;
import java.util.List;

/**
 * Generic annotation helpers. Annotations are matched by fully qualified name or by simple name so
 * that noapi never needs the annotation libraries (Spring, Swagger, protos) on its classpath.
 */
public final class AnnotationSupport {

    private AnnotationSupport() {
    }

    public static String simpleName(String annotationName) {
        if (annotationName == null) {
            return null;
        }
        int i = annotationName.lastIndexOf('.');
        return i < 0 ? annotationName : annotationName.substring(i + 1);
    }

    public static boolean matches(AnnotationExpr a, String... names) {
        if (a == null || names == null) {
            return false;
        }
        String fqn = a.getNameAsString();
        String simple = simpleName(fqn);
        for (String name : names) {
            if (name == null) {
                continue;
            }
            if (name.equals(fqn) || name.equals(simple)) {
                return true;
            }
        }
        return false;
    }

    public static AnnotationExpr find(NodeWithAnnotations<?> node, String... names) {
        if (node == null) {
            return null;
        }
        for (AnnotationExpr a : node.getAnnotations()) {
            if (matches(a, names)) {
                return a;
            }
        }
        return null;
    }

    public static List<AnnotationExpr> findAll(NodeWithAnnotations<?> node, String... names) {
        List<AnnotationExpr> all = new ArrayList<>();
        if (node != null) {
            for (AnnotationExpr a : node.getAnnotations()) {
                if (matches(a, names)) {
                    all.add(a);
                }
            }
        }
        return all;
    }

    public static boolean has(NodeWithAnnotations<?> node, String... names) {
        return find(node, names) != null;
    }

    public static Expression member(AnnotationExpr a, String key) {
        if (a == null) {
            return null;
        }
        if (a instanceof SingleMemberAnnotationExpr) {
            if ("value".equals(key)) {
                return ((SingleMemberAnnotationExpr) a).getMemberValue();
            }
            return null;
        }
        if (a instanceof NormalAnnotationExpr) {
            NormalAnnotationExpr n = (NormalAnnotationExpr) a;
            for (MemberValuePair pair : n.getPairs()) {
                if (pair.getNameAsString().equals(key)) {
                    return pair.getValue();
                }
            }
            if ("value".equals(key)) {
                for (MemberValuePair pair : n.getPairs()) {
                    if (pair.getNameAsString().equals("value")) {
                        return pair.getValue();
                    }
                }
            }
        }
        return null;
    }

    public static String string(AnnotationExpr a, String key, String defaultValue) {
        List<String> values = strings(a, key);
        return values.isEmpty() ? defaultValue : values.get(0);
    }

    public static List<String> strings(AnnotationExpr a, String key) {
        return stringExpressions(member(a, key));
    }

    public static Boolean bool(AnnotationExpr a, String key, Boolean defaultValue) {
        Expression e = member(a, key);
        if (e instanceof BooleanLiteralExpr) {
            return ((BooleanLiteralExpr) e).getValue();
        }
        if (e instanceof StringLiteralExpr) {
            String s = ((StringLiteralExpr) e).asString();
            if ("true".equalsIgnoreCase(s)) {
                return true;
            }
            if ("false".equalsIgnoreCase(s)) {
                return false;
            }
        }
        return defaultValue;
    }

    public static List<String> enumNames(AnnotationExpr a, String key) {
        return enumNames(member(a, key));
    }

    public static List<String> enumNames(Expression e) {
        List<String> all = new ArrayList<>();
        if (e == null) {
            return all;
        }
        if (e instanceof ArrayInitializerExpr) {
            for (Expression item : ((ArrayInitializerExpr) e).getValues()) {
                all.addAll(enumNames(item));
            }
        } else if (e instanceof NameExpr) {
            all.add(((NameExpr) e).getNameAsString());
        } else if (e instanceof FieldAccessExpr) {
            all.add(((FieldAccessExpr) e).getNameAsString());
        } else if (e instanceof StringLiteralExpr) {
            all.add(((StringLiteralExpr) e).asString());
        }
        return all;
    }

    public static List<String> classNames(AnnotationExpr a, String key) {
        return classNames(member(a, key));
    }

    public static List<String> classNames(Expression e) {
        List<String> all = new ArrayList<>();
        if (e == null) {
            return all;
        }
        if (e instanceof ArrayInitializerExpr) {
            for (Expression item : ((ArrayInitializerExpr) e).getValues()) {
                all.addAll(classNames(item));
            }
        } else if (e instanceof ClassExpr) {
            all.add(((ClassExpr) e).getTypeAsString());
        } else if (e instanceof NameExpr) {
            all.add(((NameExpr) e).getNameAsString());
        } else if (e instanceof FieldAccessExpr) {
            all.add(((FieldAccessExpr) e).toString());
        }
        return all;
    }

    public static List<String> stringExpressions(Expression e) {
        List<String> all = new ArrayList<>();
        if (e == null) {
            return all;
        }
        if (e instanceof ArrayInitializerExpr) {
            for (Expression item : ((ArrayInitializerExpr) e).getValues()) {
                all.addAll(stringExpressions(item));
            }
        } else if (e instanceof StringLiteralExpr) {
            all.add(((StringLiteralExpr) e).asString());
        } else if (e instanceof TextBlockLiteralExpr) {
            all.add(((TextBlockLiteralExpr) e).getValue());
        } else if (e instanceof NameExpr) {
            all.add(((NameExpr) e).getNameAsString());
        } else if (e instanceof FieldAccessExpr) {
            all.add(((FieldAccessExpr) e).toString());
        } else if (e instanceof IntegerLiteralExpr) {
            all.add(String.valueOf(((IntegerLiteralExpr) e).asNumber()));
        } else if (e instanceof BooleanLiteralExpr) {
            all.add(String.valueOf(((BooleanLiteralExpr) e).getValue()));
        } else if (e instanceof UnaryExpr) {
            all.add(e.toString());
        }
        return all;
    }

    public static String expressionString(Expression e) {
        if (e == null) {
            return null;
        }
        if (e instanceof StringLiteralExpr) {
            return ((StringLiteralExpr) e).asString();
        }
        if (e instanceof TextBlockLiteralExpr) {
            return ((TextBlockLiteralExpr) e).getValue();
        }
        return e.toString();
    }

    /**
     * Return the annotations of a parameter, including annotations copied from a record component
     * when the parameter has none (records keep component annotations on the record component).
     */
    public static List<AnnotationExpr> annotations(Parameter p) {
        NodeList<AnnotationExpr> a = p.getAnnotations();
        return new ArrayList<>(a);
    }
}
