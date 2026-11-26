package net.thevpc.nuts.toolbox.noapi.scan;

import java.util.ArrayList;
import java.util.List;

/**
 * A resolved Java type reference used by the schema extractor.
 */
public class JavaTypeRef {

    public String fqn;
    public String simpleName;
    public boolean primitive;
    public boolean array;
    public int arrayDimensions;
    public boolean typeVariable;
    public String typeVariableName;
    public final List<JavaTypeRef> arguments = new ArrayList<>();

    public JavaTypeRef() {
    }

    public JavaTypeRef(String fqn) {
        this.fqn = fqn;
        this.simpleName = simpleNameOf(fqn);
    }

    public static JavaTypeRef of(String fqn) {
        return new JavaTypeRef(fqn);
    }

    public static String simpleNameOf(String fqn) {
        if (fqn == null) {
            return null;
        }
        int i = fqn.lastIndexOf('.');
        return i < 0 ? fqn : fqn.substring(i + 1);
    }

    public boolean isNamed(String... names) {
        if (names == null || fqn == null) {
            return false;
        }
        for (String name : names) {
            if (name == null) {
                continue;
            }
            if (fqn.equals(name) || simpleName.equals(name)
                    || simpleName.equals(simpleNameOf(name))) {
                return true;
            }
        }
        return false;
    }

    public boolean isCollection() {
        return isNamed("java.util.List", "java.util.Set", "java.util.Collection", "java.lang.Iterable",
                "java.util.ArrayList", "java.util.LinkedList", "java.util.HashSet", "java.util.LinkedHashSet",
                "java.util.TreeSet", "java.util.SortedSet", "java.util.Queue", "java.util.Deque");
    }

    public boolean isMap() {
        return isNamed("java.util.Map", "java.util.HashMap", "java.util.LinkedHashMap", "java.util.TreeMap",
                "java.util.SortedMap", "java.util.concurrent.ConcurrentMap");
    }

    public boolean isOptional() {
        return isNamed("java.util.Optional", "net.thevpc.nuts.util.NOptional",
                "reactor.core.publisher.Mono", "reactor.core.publisher.Flux");
    }

    public JavaTypeRef unwrapOptional() {
        if (isOptional() && !arguments.isEmpty()) {
            return arguments.get(0);
        }
        return this;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (typeVariable) {
            sb.append(typeVariableName);
        } else {
            sb.append(fqn);
        }
        if (!arguments.isEmpty()) {
            sb.append("<");
            for (int i = 0; i < arguments.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(arguments.get(i));
            }
            sb.append(">");
        }
        for (int i = 0; i < arrayDimensions; i++) {
            sb.append("[]");
        }
        return sb.toString();
    }
}
