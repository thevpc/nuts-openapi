package net.thevpc.nuts.toolbox.noapi.util;

import net.thevpc.nuts.io.NPathExtensionType;
import net.thevpc.nuts.io.NPathNameParts;
import net.thevpc.nuts.text.NContentType;
import net.thevpc.nuts.text.NText;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.lib.md.MdDocument;
import net.thevpc.nuts.lib.md.MdElement;
import net.thevpc.nuts.lib.md.MdFactory;
import net.thevpc.nuts.lib.md.MdWriter;
import net.thevpc.nuts.lib.md.asciidoctor.AsciiDoctorWriter;
import net.thevpc.nuts.text.NTextStyle;
import net.thevpc.nuts.toolbox.noapi.model.FieldInfo;
import net.thevpc.nuts.toolbox.noapi.model.SupportedTargetType;
import net.thevpc.nuts.toolbox.noapi.model.TypeInfo;
import net.thevpc.nuts.util.NStringUtils;
import org.asciidoctor.Asciidoctor;
import org.asciidoctor.OptionsBuilder;
import org.asciidoctor.SafeMode;

import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class NoApiUtils {

    public static boolean isProjectMainFileName(String text) {
        if (
                (text.endsWith(".json") && !text.endsWith(".config.json"))
                        || (text.endsWith(".tson") && !text.endsWith(".config.tson"))
                        || (text.endsWith(".yaml") && !text.endsWith(".config.yaml"))
                        || (text.endsWith(".yml") && !text.endsWith(".config.yml"))
        ) {
            return true;
        }
        return false;
    }

    public static boolean isProjectConfigFileName(String text) {
        if (text.endsWith(".config.json")) {
            return true;
        }
        if (text.endsWith(".config.tson")) {
            return true;
        }
        if (text.endsWith(".config.yaml")) {
            return true;
        }
        if (text.endsWith(".config.yml")) {
            return true;
        }
        return false;
    }

    public static MdElement asTextTrimmed(String text) {
        return asText(NStringUtils.strip(text));
    }

    public static MdElement asText(String text) {
        List<MdElement> all = new ArrayList<>();
        int i = 0;
        if (text != null) {
            // '|' is the AsciiDoc table cell delimiter; escape it so a description such as
            // "QUEUED | SKIPPED | FAILED" does not split a table row. Outside a table AsciiDoc
            // renders the escaped pipe as a normal '|'.
            text = text.replace("|", "\\|");
            while (i < text.length()) {
                int j = text.indexOf("##", i);
                if (j < 0) {
                    all.add(MdFactory.text(text.substring(i)));
                    break;
                }
                String a = text.substring(i, j);
                if (a.length() > 0) {
                    all.add(MdFactory.text(a));
                }
                int j2 = text.indexOf("##", j + 2);
                if (j2 < 0) {
                    all.add(MdFactory.codeBacktick3("", text.substring(j + 2)));
                    break;
                } else {
                    all.add(MdFactory.codeBacktick3("", text.substring(j + 2, j2)));
                    i = j2 + 2;
                }
            }
        }
        return MdFactory.ofListOrEmpty(all.toArray(new MdElement[0]));
    }

    public static NElement loadElement(NPath source, NSession session) {
        return net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats.read(source,
                net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats.detect(source, null));
    }

    public static MdElement codeElementTypeInfo(TypeInfo type, boolean includeDesc,String extra,AppMessages msg) {
        // a referenced schema is rendered as a code, like the other types, and it keeps the
        // required marker that the caller appends to the type
        return "$ref".equals(type.getUserType())
                ? MdFactory.codeBacktick3("", type.getRef() + (extra == null ? "" : extra))
                :
                NoApiUtils.codeElement(type, includeDesc, extra==null?"":extra, msg);
    }

    public static MdElement codeElement(TypeInfo o, boolean includeDesc, String extra, AppMessages msg) {
        String type = "javascript";
        if ("object".equals(o.getUserType()) || "object".equals(o.getType())) {
            type = "json";
        }

        String s = toCode(o, includeDesc, "", msg);
        if (extra != null) {
            s += extra;
        }
        return MdFactory.codeBacktick3(type, s);
    }

    public static MdElement jsonTextElementInlined(Object example) {
        if (NBlankable.isBlank(example)) {
            return MdFactory.text("");
        }
        String e = jsonTextString(example);
        if (NBlankable.isBlank(e)) {
            return MdFactory.text("");
        }
        return MdFactory.codeBacktick3("json", e.replace("|", "\\|"));
    }

    public static MdElement jsonTextElement(Object example) {
        if (NBlankable.isBlank(example)) {
            return MdFactory.text("");
        }
        String e = jsonTextString(example);
        return MdFactory.codeBacktick3Paragraph("json", e);
    }

    public static String jsonTextString(Object example) {
        if (example instanceof NElement) {
            NElement t = (NElement) example;
//            if(t.isArray()) {
//                return t.asStringValue().get();
//            }
            String ss = ((NElement) example).normalize(NContentType.JSON).toPrettyString();
            return ss;
        }
        return example.toString();
    }

    public static String toCode(TypeInfo o, boolean includeDesc, String indent, AppMessages msg) {
        String descSep = "";
        if (includeDesc) {
            if (!NBlankable.isBlank(o.getDescription())) {
                descSep = " // " + o.getDescription();
            }
        }
        if (o.getRef() != null) {
            return o.getRef() + descSep;
        } else if ("object".equals(o.getUserType()) ||"object".equals(o.getType())) {
            StringBuilder sb = new StringBuilder("{");
            for (FieldInfo p : o.getFields()) {
                sb.append("\n").append(indent).append("  ").append(p.name).append(": ").append(toCode(p.schema, includeDesc, indent + "  ", msg));
            }
            sb.append("\n").append(indent).append("}");
            sb.append(descSep);
            return sb.toString();
        } else {
            String type = o.getUserType();
            switch (NStringUtils.strip(o.getUserType())) {
                case "string":
                case "enum": {
                    if (!NBlankable.isBlank(o.getMinLength()) && !NBlankable.isBlank(o.getMaxLength())) {
                        type += ("(" + o.getMinLength().trim() + "..." + o.getMaxLength().trim() + ")");
                    } else if (!NBlankable.isBlank(o.getMinLength())) {
                        type += (">=" + o.getMinLength().trim());
                    } else if (!NBlankable.isBlank(o.getMinLength())) {
                        type += ("<=" + o.getMinLength().trim());
                    }
                    if (o.getEnumValues() != null && o.getEnumValues().size() > 0) {
                        type += " " + msg.get("ALLOWED").get() + " {";
                        type += o.getEnumValues().stream().map(x -> x == null ? "null" : ("'" + x + "'")).collect(Collectors.joining(", "));
                        type += "}";
                    }
                    break;
                }
                case "integer":
                case "number": {
                    if (!NBlankable.isBlank(o.getMinLength()) && !NBlankable.isBlank(o.getMaxLength())) {
                        type += ("(" + o.getMinLength().trim() + "..." + o.getMaxLength().trim() + ")");
                    } else if (!NBlankable.isBlank(o.getMinLength())) {
                        type += (">=" + o.getMinLength().trim());
                    } else if (!NBlankable.isBlank(o.getMinLength())) {
                        type += ("<=" + o.getMinLength().trim());
                    }
                    if (o.getEnumValues() != null && o.getEnumValues().size() > 0) {
                        type += " " + msg.get("ALLOWED").get() + " {";
                        type += o.getEnumValues().stream().map(x -> x == null ? "null" : x).collect(Collectors.joining(", "));
                        type += "}";
                    }
                    break;
                }
                case "boolean": {
                    if (o.getEnumValues() != null && o.getEnumValues().size() > 0) {
                        type += " " + msg.get("ALLOWED").get() + " {";
                        type += o.getEnumValues().stream().map(x -> x == null ? "null" : x).collect(Collectors.joining(", "));
                        type += "}";
                    }
                }
            }
            return type + descSep;
        }
    }

    public static SupportedTargetType resolveTarget(String target, SupportedTargetType def) {
        if (target == null) {
            return def;
        } else if (target.endsWith(".pdf")) {
            return SupportedTargetType.PDF;
        } else if (target.equals(".adoc")) {
            return SupportedTargetType.ADOC;
        }
        return def;
    }

    public static NPath addExtension(NPath sourcePath, NPath parent, NPath target, SupportedTargetType targetType, String version) {
        sourcePath = sourcePath.normalize().toAbsolute();
        String e = targetType.name().toLowerCase();
        if (parent == null) {
            parent = sourcePath.parent();
        }
        if (NBlankable.isBlank(target) || target.name().equals(".pdf") || target.name().equals(".adoc") || target.name().equals(".json")) {
            NPathNameParts smartParts = sourcePath.nameParts(NPathExtensionType.SMART);
            target = parent.resolve(smartParts.baseName()
                    + (NBlankable.isBlank(version) ? "" : ("-" + version))
                    + "." + smartParts.extension());
        }
        return NoApiUtils.addExtension(target, e);
    }

    public static NPath addExtension(NPath source, String ext) {
        NPath path = source.normalize().toAbsolute();
        String n = path.name();
        n = NPath.of(n).nameParts(NPathExtensionType.SMART).baseName() + "." + ext;
        return path.parent().resolve(n);
    }

    public static void writeAdoc(MdDocument md, NPath target, boolean keep, SupportedTargetType type) {
        NSession session = NSession.of();
        boolean trace = keep && session.isPlainTrace();
        String temp = null;
        String adocFile = null;
        String pdfFile = null;
        boolean pdf = type == SupportedTargetType.PDF;
        if (pdf) {
            if (keep) {
                temp = NoApiUtils.addExtension(target, "adoc").toString();
            } else {
                temp = NPath
                        .ofTempFile("temp.adoc").toString();
            }
            adocFile = temp;
        } else {
            adocFile = target.toString();
        }
        if (new File(adocFile).getParentFile() != null) {
            new File(adocFile).getParentFile().mkdirs();
        }

        try (MdWriter mw = new AsciiDoctorWriter(NPath.of(adocFile))) {
            mw.write(md);
        }
        if (trace) {
            if (pdf) {
                session.out().println(NMsg.ofC("generated src %s",
                        NText.ofStyled(
                                adocFile, NTextStyle.primary4()
                        )
                ));
            }
        }
        if (pdf) {
            pdfFile = NoApiUtils.addExtension(target, "pdf").toString();
            if (new File(pdfFile).getParentFile() != null) {
                new File(pdfFile).getParentFile().mkdirs();
            }
            Asciidoctor asciidoctor = Asciidoctor.Factory.create();
            String outfile = asciidoctor.convertFile(new File(adocFile),
                    OptionsBuilder.options()
                            //                            .inPlace(true)
                            .backend("pdf")
                            .safe(SafeMode.UNSAFE)
                            .toFile(new File(pdfFile))
            );
            if (session.isPlainTrace()) {
                session.out().println(NMsg.ofC("generate  pdf file %s", NPath.of(pdfFile)));
            }
            if (!keep) {
                new File(temp).delete();
            }
        }
    }

    public static String toValidFileName(String target) {
        StringBuilder targetSb = new StringBuilder();
        for (char c : target.toCharArray()) {
            switch (c) {
                case '\\':
                case '/':
                case '\n':
                case '\t':
                case '\0':
                case '<':
                case '>':
                case '?':
                case '*':
                case '[':
                case ']':
                case '(':
                case ')':
                case '{':
                case '}': {
                    targetSb.append('_');
                    break;
                }
                default: {
                    targetSb.append(c);
                }
            }
        }
        return target.toString();
    }
}
