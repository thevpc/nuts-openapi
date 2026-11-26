package net.thevpc.nuts.toolbox.noapi;

import net.thevpc.nuts.app.NAppComplete;
import net.thevpc.nuts.app.NApplication;
import net.thevpc.nuts.app.NApp;
import net.thevpc.nuts.app.NAppRun;
import net.thevpc.nuts.cmdline.NCmdLine;
import net.thevpc.nuts.cmdline.NArg;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFileKind;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoapiConvertCommand;
import net.thevpc.nuts.toolbox.noapi.model.NoapiCmdData;
import net.thevpc.nuts.toolbox.noapi.model.OpenAPIFormat;
import net.thevpc.nuts.toolbox.noapi.service.NOpenAPIService;
import net.thevpc.nuts.util.NAssert;
import net.thevpc.nuts.text.NMsg;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@NApp
public class NoapiMain {

    private NOpenAPIService service;
    private final NoapiCmdData ref = new NoapiCmdData();

    private final List<NoapiCmdData> data = new ArrayList<>();
    private boolean convertTokenSeen = false;

    public static void main(String[] args) {
        NApplication.builder(args).run();
    }

    private NCmdLine parseCmdLine() {
        convertTokenSeen = false;
        NCmdLine cmdLine = NApplication.of().cmdLine();
        cmdLine
                .matcher()
                .when("--yaml").asTrueFlag(a -> {
                    ref.setOpenAPIFormat(OpenAPIFormat.YAML);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setOpenAPIFormat(OpenAPIFormat.YAML);
                    }
                })
                .when("--json").asTrueFlag(a -> {
                    ref.setOpenAPIFormat(OpenAPIFormat.JSON);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setOpenAPIFormat(OpenAPIFormat.JSON);
                    }
                })
                .when("--tson").asTrueFlag(a -> {
                    ref.setOpenAPIFormat(OpenAPIFormat.TSON);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setOpenAPIFormat(OpenAPIFormat.TSON);
                    }
                })
                .when("--keep").asFlag(a -> {
                    ref.setKeep(a.booleanValue());
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setKeep(a.booleanValue());
                    }
                })
                .when("--vars").asEntry(a -> {
                    String vars = a.getStringValue().get();
                    ref.setVars(vars);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setVars(vars);
                    }
                })
                .when("--var").asEntry(a -> {
                    String vars = a.getStringValue().get();
                    NArg b = NArg.of(vars);
                    ref.getVarsMap().put(b.getKey().toStringLiteral(), b.literalValue().toStringLiteral());
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getVarsMap().put(b.getKey().toStringLiteral(), b.literalValue().toStringLiteral());
                    }
                })
                .when("--open-api").asFlag(a -> {
                    ref.setOpenAPI(a.booleanValue());
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setOpenAPI(a.booleanValue());
                    }
                })
                .when("--pdf").asTrueFlag(a -> {
                    ref.setCommand("pdf");
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCommand("pdf");
                    }
                })
                .when("--target").asEntry(a -> {
                    String target = a.getStringValue().get();
                    if (target.contains("*")) {
                        ref.setTarget(target);
                    }
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setTarget(target);
                    }
                })
                .when("--convert").asTrueFlag(a -> {
                    ref.setCommand("convert");
                })
                .when("--import").asTrueFlag(a -> {
                    ref.setCommand("import");
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCommand("import");
                    }
                })
                .when("--batch").asTrueFlag(a -> {
                    ref.setCommand("batch");
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCommand("batch");
                    }
                })
                .when("--module").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getModules().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getModules().add(v);
                    }
                })
                .when("--limit").asEntry(a -> {
                    int v = a.getIntValue().get();
                    ref.setLimit(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setLimit(v);
                    }
                })
                .when("--scan").asTrueFlag(a -> {
                    ref.setCommand("import");
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCommand("import");
                    }
                })
                .when("--config").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setConfig(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setConfig(v);
                    }
                })
                .when("--source").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getSources().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getSources().add(v);
                    }
                })
                .when("--schema-source").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getSchemaSources().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getSchemaSources().add(v);
                    }
                })
                .when("--include").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getIncludes().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getIncludes().add(v);
                    }
                })
                .when("--exclude").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getExcludes().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getExcludes().add(v);
                    }
                })
                .when("--group").asEntry(a -> {
                    String v = a.getStringValue().get();
                    int eq = v.indexOf('=');
                    String name = eq < 0 ? "Default" : v.substring(0, eq);
                    String pattern = eq < 0 ? v : v.substring(eq + 1);
                    ref.addGroup(name, pattern);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).addGroup(name, pattern);
                    }
                })
                .when("--server").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.getServers().add(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).getServers().add(v);
                    }
                })
                .when("--title").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setTitle(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setTitle(v);
                    }
                })
                .when("--version").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setVersion(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setVersion(v);
                    }
                })
                .when("--document-id").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setDocumentId(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setDocumentId(v);
                    }
                })
                .when("--security-scheme").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setSecurityScheme(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setSecurityScheme(v);
                    }
                })
                .when("--include-hidden").asFlag(a -> {
                    boolean v = a.booleanValue();
                    ref.setIncludeHidden(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setIncludeHidden(v);
                    }
                })
                .when("--dry-run").asFlag(a -> {
                    boolean v = a.booleanValue();
                    ref.setDryRun(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setDryRun(v);
                    }
                })
                .when("--from").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setFrom(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setFrom(v);
                    }
                })
                .when("--to").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setTo(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setTo(v);
                    }
                })
                .when("--kind").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setKind(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setKind(v);
                    }
                })
                .when("--style").asEntry(a -> {
                    boolean condensed = !"plain".equalsIgnoreCase(a.getStringValue().get());
                    ref.setCondensed(condensed);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCondensed(condensed);
                    }
                })
                .when("--force").asFlag(a -> {
                    boolean f = a.booleanValue();
                    ref.setForce(f);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setForce(f);
                    }
                })
                .when("--merge").asFlag(a -> {
                    boolean f = a.booleanValue();
                    ref.setMerge(f);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setMerge(f);
                    }
                })
                .when("--lock").asFlag(a -> {
                    boolean f = a.booleanValue();
                    ref.setLock(f);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setLock(f);
                    }
                })
                .when("--lock-file").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setLockFile(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setLockFile(v);
                    }
                })
                .when("--check").asFlag(a -> {
                    boolean f = a.booleanValue();
                    ref.setCheck(f);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setCheck(f);
                    }
                })
                .when("--strict").asFlag(a -> {
                    boolean f = a.booleanValue();
                    ref.setStrict(f);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setStrict(f);
                    }
                })
                .when("--output", "-o").asEntry(a -> {
                    String v = a.getStringValue().get();
                    ref.setOutput(v);
                    if (!data.isEmpty()) {
                        data.get(data.size() - 1).setOutput(v);
                    }
                })
                .whenNonOption().asArg(a -> {
                    if (!convertTokenSeen && data.isEmpty() && "pdf".equals(a.image())) {
                        convertTokenSeen = true;
                        ref.setCommand("pdf");
                        return;
                    }
                    if (!convertTokenSeen && data.isEmpty() && "convert".equals(a.image())) {
                        convertTokenSeen = true;
                        ref.setCommand("convert");
                        return;
                    }
                    if (!convertTokenSeen && data.isEmpty() && "import".equals(a.image())) {
                        convertTokenSeen = true;
                        ref.setCommand("import");
                        return;
                    }
                    if (!convertTokenSeen && data.isEmpty() && "scan".equals(a.image())) {
                        convertTokenSeen = true;
                        ref.setCommand("import");
                        return;
                    }
                    if (!convertTokenSeen && data.isEmpty() && "batch".equals(a.image())) {
                        convertTokenSeen = true;
                        ref.setCommand("batch");
                        return;
                    }
                    NoapiCmdData c = copy(ref);
                    c.setPath(a.image());
                    data.add(c);
                })
                .requireAll();
        return cmdLine;
    }

    private static NoapiCmdData copy(NoapiCmdData ref) {
        NoapiCmdData c = new NoapiCmdData();
        c.setCommand(ref.getCommand());
        c.setKeep(ref.isKeep());
        c.setOpenAPI(ref.isOpenAPI());
        c.setTarget(ref.getTarget());
        c.setVars(ref.getVars());
        c.setVarsMap(new HashMap<>(ref.getVarsMap()));
        c.setOpenAPIFormat(ref.getOpenAPIFormat());
        c.setFrom(ref.getFrom());
        c.setTo(ref.getTo());
        c.setKind(ref.getKind());
        c.setCondensed(ref.isCondensed());
        c.setForce(ref.isForce());
        c.setMerge(ref.isMerge());
        c.setLock(ref.isLock());
        c.setLockFile(ref.getLockFile());
        c.setCheck(ref.isCheck());
        c.setStrict(ref.isStrict());
        c.setOutput(ref.getOutput());
        c.setConfig(ref.getConfig());
        c.setTitle(ref.getTitle());
        c.setVersion(ref.getVersion());
        c.setDocumentId(ref.getDocumentId());
        c.setSecurityScheme(ref.getSecurityScheme());
        c.setIncludeHidden(ref.isIncludeHidden());
        c.setDryRun(ref.isDryRun());
        c.getSources().addAll(ref.getSources());
        c.getSchemaSources().addAll(ref.getSchemaSources());
        c.getIncludes().addAll(ref.getIncludes());
        c.getExcludes().addAll(ref.getExcludes());
        c.getServers().addAll(ref.getServers());
        c.getModules().addAll(ref.getModules());
        c.setLimit(ref.getLimit());
        for (Map.Entry<String, List<String>> e : ref.getGroups().entrySet()) {
            for (String p : e.getValue()) {
                c.addGroup(e.getKey(), p);
            }
        }
        return c;
    }

    @NAppComplete
    public void complete() {
        parseCmdLine().printCompleteResult();
    }

    @NAppRun
    public void run() {
        NSession session = NSession.of();
        this.service = new NOpenAPIService(session);
        ref.setCommand("pdf");
        NCmdLine cmdLine = parseCmdLine();

        if (data.isEmpty()) {
            NoapiCmdData c = copy(ref);
            c.setPath(NPath.ofUserDirectory().toString());
            data.add(c);
        }
        for (NoapiCmdData d : data) {
            NAssert.requireNamedNonBlank(d.getPath(), "path");
            if (!"pdf".equals(d.getCommand()) && !"convert".equals(d.getCommand())
                    && !"import".equals(d.getCommand()) && !"batch".equals(d.getCommand())) {
                cmdLine.throwUnexpectedArgument(NMsg.ofC("unsupported command %s", d.getCommand()));
            }
        }

        for (NoapiCmdData d : data) {
            switch (d.getCommand()) {
                case "pdf": {
                    NOpenAPIService service = new NOpenAPIService(session);
                    service.run(d.getPath(), d.getTarget(), d.getVars(), d.getVarsMap(), d.isKeep(),
                            d.getOpenAPIFormat(), d.isStrict(), d.getLockFile(), d.isLock(), d.isCheck());
                    break;
                }
                case "batch": {
                    net.thevpc.nuts.toolbox.noapi.scan.NoapiBatchCommand.Options o =
                            new net.thevpc.nuts.toolbox.noapi.scan.NoapiBatchCommand.Options()
                                    .setRoot(d.getPath())
                                    .setConfig(d.getConfig())
                                    .setOutputDir(d.getOutput())
                                    .setLimit(d.getLimit())
                                    .setForce(d.isForce())
                                    .setKeep(d.isKeep())
                                    .setStrict(d.isStrict())
                                    .setDryRun(d.isDryRun())
                                    .setTarget(d.getTarget());
                    for (String m : d.getModules()) {
                        o.addModule(m);
                    }
                    net.thevpc.nuts.toolbox.noapi.scan.NoapiBatchCommand.Result r =
                            net.thevpc.nuts.toolbox.noapi.scan.NoapiBatchCommand.run(session, o);
                    session.out().println(NMsg.ofC("batch: %s module(s), %s generated, %s failure(s)",
                            r.total, r.generated, r.failures.size()));
                    for (String f : r.failures) {
                        session.err().println(NMsg.ofC("  %s", f));
                    }
                    break;
                }
                case "import": {
                    net.thevpc.nuts.toolbox.noapi.scan.NoapiImportCommand.Options o =
                            new net.thevpc.nuts.toolbox.noapi.scan.NoapiImportCommand.Options()
                                    .setInput(d.getPath())
                                    .setConfig(d.getConfig())
                                    .setOutput(d.getOutput())
                                    .setTitle(d.getTitle())
                                    .setVersion(d.getVersion())
                                    .setDocumentId(d.getDocumentId())
                                    .setSecurityScheme(d.getSecurityScheme())
                                    .setCondensed(d.isCondensed())
                                    .setForce(d.isForce())
                                    .setMerge(d.isMerge())
                                    .setStrict(d.isStrict())
                                    .setIncludeHidden(d.isIncludeHidden())
                                    .setDryRun(d.isDryRun());
                    for (String s : d.getSources()) {
                        o.addSource(s);
                    }
                    for (String s : d.getSchemaSources()) {
                        o.addSchemaSource(s);
                    }
                    for (String s : d.getIncludes()) {
                        o.addInclude(s);
                    }
                    for (String s : d.getExcludes()) {
                        o.addExclude(s);
                    }
                    for (String s : d.getServers()) {
                        o.addServer(s);
                    }
                    for (Map.Entry<String, List<String>> e : d.getGroups().entrySet()) {
                        for (String p : e.getValue()) {
                            o.addGroup(e.getKey(), p);
                        }
                    }
                    if (d.getTo() != null) {
                        o.setFormat(d.getTo());
                    } else if (d.getOpenAPIFormat() != null) {
                        o.setFormat(d.getOpenAPIFormat().name());
                    }
                    net.thevpc.nuts.toolbox.noapi.scan.NoapiImportCommand.Result r =
                            net.thevpc.nuts.toolbox.noapi.scan.NoapiImportCommand.run(o);
                    session.out().println(NMsg.ofC("scanned %s operation(s), %s schema(s) -> %s%s",
                            r.scan().operationCount(), r.scan().schemas().size(), r.output(),
                            r.condensed() ? " (condensed)" : ""));
                    for (net.thevpc.nuts.toolbox.noapi.scan.ScanDiagnostics.Entry e : r.scan().diagnostics().entries()) {
                        if (e.getLevel() != net.thevpc.nuts.toolbox.noapi.scan.ScanDiagnostics.Level.INFO) {
                            session.err().println(NMsg.ofC("%s", e.toString()));
                        }
                    }
                    if (r.note() != null) {
                        session.out().println(NMsg.ofC("note: %s", r.note()));
                    }
                    break;
                }
                case "convert": {
                    NoapiConvertCommand.Options o = new NoapiConvertCommand.Options()
                            .setInput(d.getPath())
                            .setOutput(d.getOutput())
                            .setForce(d.isForce())
                            .setStrict(d.isStrict())
                            .setCondensed(d.isCondensed());
                    if (d.getFrom() != null) {
                        o.setFrom(NoApiFormat.parse(d.getFrom()).orNull());
                    }
                    if (d.getTo() != null) {
                        NoApiFormat to = NoApiFormat.parse(d.getTo()).orNull();
                        if (to != null) {
                            o.setTo(to);
                        }
                    } else if (d.getOpenAPIFormat() != null) {
                        o.setTo(NoApiFormat.of(d.getOpenAPIFormat()));
                    }
                    if (d.getKind() != null) {
                        NoApiFileKind k = NoApiFileKind.parse(d.getKind()).orNull();
                        if (k != null) {
                            o.setKind(k);
                        }
                    }
                    NoapiConvertCommand.Result r = NoapiConvertCommand.run(o);
                    session.out().println(NMsg.ofC("converted %s -> %s%s",
                            d.getPath(), r.output(),
                            r.condensed() ? " (condensed)" : ""));
                    if (r.note() != null) {
                        session.out().println(NMsg.ofC("note: %s", r.note()));
                    }
                    break;
                }
            }
        }
    }


}
