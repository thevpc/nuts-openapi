package net.thevpc.nuts.toolbox.noapi.scan;

import java.util.*;
import java.util.regex.Pattern;

/**
 * Selector based filtering. Supported prefixes:
 * <ul>
 *   <li>{@code package:} Java package glob</li>
 *   <li>{@code class:} simple or fully qualified class name glob</li>
 *   <li>{@code method:} Java method name glob</li>
 *   <li>{@code path:} final REST path glob</li>
 *   <li>{@code folder:} source path glob</li>
 *   <li>{@code annotation:} annotation simple name or fully qualified name</li>
 *   <li>{@code group:} group name glob</li>
 * </ul>
 * A pattern without a prefix is matched against class, method, folder and path.
 */
public class ScanFilters {

    private final List<String> includes;
    private final List<String> excludes;
    private final LinkedHashMap<String, List<String>> groups;

    public ScanFilters() {
        this(Collections.emptyList(), Collections.emptyList(), Collections.emptyMap());
    }

    public ScanFilters(List<String> includes, List<String> excludes, Map<String, List<String>> groups) {
        this.includes = includes == null ? new ArrayList<>() : new ArrayList<>(includes);
        this.excludes = excludes == null ? new ArrayList<>() : new ArrayList<>(excludes);
        this.groups = new LinkedHashMap<>();
        if (groups != null) {
            for (Map.Entry<String, List<String>> e : groups.entrySet()) {
                this.groups.put(e.getKey(), e.getValue() == null ? new ArrayList<>() : new ArrayList<>(e.getValue()));
            }
        }
    }

    public boolean matches(String className, String packageName, String folder, String methodName,
                           String path, Set<String> annotations, String group) {
        if (annotations == null) {
            annotations = Collections.emptySet();
        }
        boolean included = includes.isEmpty();
        for (String p : includes) {
            if (matchesOne(p, className, packageName, folder, methodName, path, annotations, group)) {
                included = true;
                break;
            }
        }
        if (!included) {
            return false;
        }
        for (String p : excludes) {
            if (matchesOne(p, className, packageName, folder, methodName, path, annotations, group)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesOne(String pattern, String className, String packageName, String folder,
                               String methodName, String path, Set<String> annotations, String group) {
        if (pattern == null || pattern.trim().isEmpty()) {
            return false;
        }
        String p = pattern.trim();
        int colon = p.indexOf(':');
        if (colon > 0) {
            String prefix = p.substring(0, colon).toLowerCase();
            String value = p.substring(colon + 1);
            switch (prefix) {
                case "package":
                    return glob(value, packageName);
                case "class":
                case "type":
                    return glob(value, className) || glob(value, JavaTypeRef.simpleNameOf(className));
                case "method":
                case "operation":
                    return glob(value, methodName);
                case "path":
                case "url":
                    return glob(value, path);
                case "folder":
                case "file":
                case "source":
                    return glob(value, folder);
                case "annotation":
                case "annot":
                    for (String a : annotations) {
                        if (glob(value, a) || glob(value, JavaTypeRef.simpleNameOf(a))) {
                            return true;
                        }
                    }
                    return false;
                case "group":
                case "tag":
                    return glob(value, group);
                default:
                    break;
            }
        }
        return glob(p, className)
                || glob(p, JavaTypeRef.simpleNameOf(className))
                || glob(p, methodName)
                || glob(p, folder)
                || glob(p, path);
    }

    public String groupFor(String className, String packageName, String folder, String methodName,
                           String path, Set<String> annotations, String explicitGroup) {
        if (explicitGroup != null && !explicitGroup.trim().isEmpty()) {
            return explicitGroup;
        }
        for (Map.Entry<String, List<String>> e : groups.entrySet()) {
            for (String p : e.getValue()) {
                if (matchesOne(p, className, packageName, folder, methodName, path, annotations, null)) {
                    return e.getKey();
                }
            }
        }
        return null;
    }

    public LinkedHashMap<String, List<String>> groups() {
        return groups;
    }

    public List<String> includes() {
        return includes;
    }

    public List<String> excludes() {
        return excludes;
    }

    /**
     * A small glob matcher: {@code *} does not cross {@code /}, {@code **} does. {@code ?} matches
     * one character. The whole value must match.
     */
    public static boolean glob(String pattern, String value) {
        if (pattern == null) {
            return false;
        }
        if (value == null) {
            return false;
        }
        return Pattern.compile(globToRegex(pattern)).matcher(value).matches();
    }

    public static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*':
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                        sb.append(".*");
                        i++;
                    } else {
                        sb.append("[^/]*");
                    }
                    break;
                case '?':
                    sb.append('.');
                    break;
                case '.':
                case '\\':
                case '+':
                case '(':
                case ')':
                case '[':
                case ']':
                case '{':
                case '}':
                case '^':
                case '$':
                case '|':
                    sb.append('\\').append(c);
                    break;
                default:
                    sb.append(c);
            }
        }
        sb.append('$');
        return sb.toString();
    }
}
