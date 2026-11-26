package net.thevpc.nuts.toolbox.noapi.service;

import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NPathExtensionType;
import net.thevpc.nuts.io.NPathNameParts;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.lib.md.*;
import net.thevpc.nuts.toolbox.noapi.model.DocItemInfo;
import net.thevpc.nuts.toolbox.noapi.model.MConf;
import net.thevpc.nuts.toolbox.noapi.service.docs.ConfigMarkdownGenerator;
import net.thevpc.nuts.toolbox.noapi.service.docs.MainMarkdownGenerator;
import net.thevpc.nuts.toolbox.noapi.model.SupportedTargetType;
import net.thevpc.nuts.toolbox.noapi.model.OpenAPIFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormat;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiFormats;
import net.thevpc.nuts.toolbox.noapi.convert.CondensedTsonDesugarer;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiConversion;
import net.thevpc.nuts.toolbox.noapi.convert.NoApiDiagnostics;
import net.thevpc.nuts.toolbox.noapi.store.swagger.SwaggerStore;
import net.thevpc.nuts.toolbox.noapi.util.AppMessages;
import net.thevpc.nuts.toolbox.noapi.util.NoApiUtils;
import net.thevpc.nuts.util.NBlankable;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.util.NNoSuchElementException;

import java.util.*;
import java.util.stream.Collectors;

public class NOpenAPIService {

    private NSession session;
    private AppMessages msg;
    private List<String> defaultAdocHeaders = Arrays.asList(
            ":source-highlighter: coderay",
            ":icons: font",
            ":icon-set: pf",
            ":doctype: book",
            ":toc:",
            ":toclevels: 3",
            ":appendix-caption: Appx",
            ":sectnums:",
            ":chapter-label:"
    );
    ;

    public NOpenAPIService(NSession session) {
        this.session = session;
        msg = new AppMessages(null, getClass().getResource("/net/thevpc/nuts/toolbox/noapi/messages-en.json"));
    }

    public NPath resolvePath(String source) {
        NPath sourcePath = NPath.of(source).normalize().toAbsolute();
        if (!sourcePath.exists()) {
            throw new NNoSuchElementException(NMsg.ofC("file not found %s", sourcePath));
        }
        if (sourcePath.isDirectory()) {
            List<NPath> found = sourcePath.list().stream().filter(x -> NoApiUtils.isProjectMainFileName(x.name())).collect(Collectors.toList());
            if (found.size() == 1) {
                return found.get(0);
            }
            if (found.isEmpty()) {
                throw new NNoSuchElementException(NMsg.ofC("missing json files in folder %s", sourcePath));
            }
            throw new NNoSuchElementException(NMsg.ofC("too many json files in folder %s", sourcePath));
        }
        return sourcePath;
    }

    public void run(String source, String target, String varsPath, Map<String, String> varsMap, boolean keep) {
        run(source, target, varsPath, varsMap, keep, null);
    }

    public void run(String source, String target, String varsPath, Map<String, String> varsMap, boolean keep, OpenAPIFormat formatOverride) {
        run(source, target, varsPath, varsMap, keep, formatOverride, false);
    }

    public void run(String source, String target, String varsPath, Map<String, String> varsMap, boolean keep, OpenAPIFormat formatOverride, boolean strict) {
        run(source, target, varsPath, varsMap, keep, formatOverride, strict, null, false, false);
    }

    public void run(String source, String target, String varsPath, Map<String, String> varsMap, boolean keep,
                    OpenAPIFormat formatOverride, boolean strict,
                    String lockFile, boolean lock, boolean check) {

        NPath sourcePath = resolvePath(source);
        if (session.isPlainTrace()) {
            session.out().println(NMsg.ofC("read open-api file %s", sourcePath));
        }
        String sourceBaseName = sourcePath.nameParts(NPathExtensionType.SMART).baseName();
        MStoreAndModel rmodel=new MStoreAndModel();
        NoApiFormat format = NoApiFormats.detect(sourcePath, NoApiFormat.of(formatOverride));
        NElement sourceElement = readApi(sourcePath, format, strict);
        if (!net.thevpc.nuts.toolbox.noapi.scan.ApiScanSupport.hasScan(sourceElement) && (lock || check)) {
            throw new IllegalStateException("--lock/--check require an 'apis' scan section in " + sourcePath);
        }
        if (net.thevpc.nuts.toolbox.noapi.scan.ApiScanSupport.hasScan(sourceElement)) {
            net.thevpc.nuts.toolbox.noapi.scan.ApiScanSupport.Result scanned =
                    net.thevpc.nuts.toolbox.noapi.scan.ApiScanSupport.apply(
                            sourceElement, sourcePath, strict, lockFile, lock, check);
            sourceElement = scanned.document;
            if (scanned.operationCount > 0 && session.isPlainTrace()) {
                session.out().println(NMsg.ofC("scanned %s operation(s) from sources", scanned.operationCount));
            }
            if (scanned.lockWritten) {
                session.out().println(NMsg.ofC("wrote scan lock %s", scanned.lockFile));
            } else if (check && scanned.lockFile != null) {
                session.out().println(NMsg.ofC("scan lock is up to date %s", scanned.lockFile));
            }
            for (net.thevpc.nuts.toolbox.noapi.scan.ScanDiagnostics.Entry e : scanned.diagnostics.entries()) {
                if (e.getLevel() == net.thevpc.nuts.toolbox.noapi.scan.ScanDiagnostics.Level.ERROR) {
                    session.err().println(NMsg.ofC("%s", e.toString()));
                } else if (e.getLevel() == net.thevpc.nuts.toolbox.noapi.scan.ScanDiagnostics.Level.WARNING
                        && session.isPlainTrace()) {
                    session.err().println(NMsg.ofC("%s", e.toString()));
                }
            }
            if (strict) {
                NoApiConversion.validateExamples(sourceElement, sourcePath.name());
            } else {
                NoApiConversion.validateExamplesWarnOnly(sourceElement, sourcePath.name());
            }
        }
        rmodel.format = format;
        rmodel.store = new SwaggerStore();
        rmodel.model = rmodel.store.loadStoreModel(sourceElement);
        rmodel.keep=keep;
        rmodel.sourcePath=sourcePath;
        rmodel.target=target;

        if (!NBlankable.isBlank(varsPath)) {
            Map<Object, Object> m=rmodel.store.loadVars(varsPath);
            for (Map.Entry<Object, Object> o : m.entrySet()) {
                rmodel.vars.put(String.valueOf(o.getKey()), String.valueOf(o.getValue()));
            }
        }
        if (varsMap != null) {
            rmodel.vars.putAll(varsMap);
        }

        List<DocItemInfo> docInfos = rmodel.model.getMultiDocuments();
        if (docInfos.isEmpty()) {
            docInfos.add(new DocItemInfo());
        }
        String documentVersion = rmodel.model.getVersion();

//        Path path = Paths.get("/data/from-git/RapiPdf/docs/specs/maghrebia-api-1.1.2.yml");
        rmodel.targetType = NoApiUtils.resolveTarget(target, SupportedTargetType.PDF);
        rmodel.sourceFolder = rmodel.sourcePath.parent();
        rmodel.parentPath = rmodel.sourceFolder.resolve("dist-version-" + documentVersion);
        NPath targetPathObj = NoApiUtils.addExtension(sourcePath, rmodel.parentPath, NPath.of(target), rmodel.targetType, documentVersion);

        //start copying json file
        NPath openApiFileCopy = targetPathObj.resolveSibling(targetPathObj.nameParts(NPathExtensionType.SMART).baseName() + "." + rmodel.sourcePath.nameParts(NPathExtensionType.SHORT).extension());
        rmodel.sourcePath.copyTo(openApiFileCopy);
        if (session.isPlainTrace()) {
            session.out().println(NMsg.ofC("copy open-api file %s", openApiFileCopy));
        }
        List<NPath> allConfigFiles = searchConfigPaths(rmodel.sourceFolder, sourceBaseName);
        for (DocItemInfo docInfo : docInfos) {
            String filePart = "";
            if (docInfo.id != null) {
                filePart = "-" + docInfo.id;
            }
            MFileInfo mFileInfo = new MFileInfo(rmodel, filePart, docInfo);
            for (NPath cf : allConfigFiles) {
                generateConfigDocumentFromFile(mFileInfo, cf, targetPathObj);
            }
            generateMainDocumentFromFile(mFileInfo, targetPathObj, mFileInfo.rmodel.sourceFolder);

        }
    }

    /**
     * Reads an OpenAPI document in the given format into a single {@link NElement} pivot. TSON
     * input is passed through the condensed desugarer so both the condensed dialect and plain
     * TSON are accepted; JSON/YAML are read as-is.
     */
    public static NElement readApi(NPath sourcePath, NoApiFormat format) {
        return readApi(sourcePath, format, false);
    }

    public static NElement readApi(NPath sourcePath, NoApiFormat format, boolean strict) {
        NElement element = NoApiFormats.read(sourcePath, format);
        if (format == NoApiFormat.TSON) {
            NoApiDiagnostics diagnostics = new NoApiDiagnostics(sourcePath.name());
            element = new CondensedTsonDesugarer(diagnostics).desugar(element);
        }
        if (strict) {
            NoApiConversion.validateExamples(element, sourcePath.name());
        } else {
            NoApiConversion.validateExamplesWarnOnly(element, sourcePath.name());
        }
        return element;
    }

    /**
     * Reads a NoAPI config document into a single {@link NElement} pivot.
     */
    public static NElement readConfig(NPath configPath, NoApiFormat format) {
        NElement element = NoApiFormats.read(configPath, format);
        if (format == NoApiFormat.TSON) {
            NoApiDiagnostics diagnostics = new NoApiDiagnostics(configPath.name());
            element = new CondensedTsonDesugarer(diagnostics).desugarConfig(element);
        }
        return element;
    }

    private List<NPath> searchConfigPaths(NPath sourceFolder, String sourceBaseName) {
        return sourceFolder.stream().filter(
                (NPath x) ->
                {
                    return NoApiUtils.isProjectConfigFileName(x.name())
                            && (
                            x.name().startsWith(sourceBaseName + ".")
                                    || x.name().startsWith(sourceBaseName + "-")
                                    || x.name().startsWith(sourceBaseName + "_")
                    );
                }
        ).withDescription(NDescribables.ofDesc("config files")).toList();
    }

    private void generateMainDocumentFromFile(MFileInfo mFileInfo, NPath targetPathObj, NPath sourceFolder) {
        MainMarkdownGenerator mg = new MainMarkdownGenerator(msg);
        MdDocument md = mg.createMarkdown(mFileInfo, sourceFolder, defaultAdocHeaders);
        NoApiUtils.writeAdoc(md, targetPathObj.resolveSibling(targetPathObj.nameParts(NPathExtensionType.SMART).toName("${base}" + mFileInfo.filePart + "${fullExtension}")),
                mFileInfo.rmodel.keep,
                mFileInfo.rmodel.targetType);
    }

    private void generateConfigDocumentFromFile(MFileInfo mFileInfo, NPath cf, NPath targetPathObj) {
        NoApiFormat configFormat = NoApiFormats.detect(cf, null);
        NElement confElement = readConfig(cf, configFormat);
        MConf confFile = mFileInfo.rmodel.store.loadConfigFile(confElement);
        //remove version, will be added later
        NPathNameParts smartParts = cf.nameParts(NPathExtensionType.SMART);
        NPath configFileCopy = targetPathObj.resolveSibling(smartParts.baseName() + mFileInfo.filePart + "-" + mFileInfo.rmodel.model.getVersion() + "." + smartParts.extension());
        cf.copyTo(configFileCopy);
        if (session.isPlainTrace()) {
            session.out().println(NMsg.ofC("copy  config  file %s", configFileCopy));
        }
        NPath targetPathObj2 = NoApiUtils.addExtension(mFileInfo.rmodel.sourcePath, mFileInfo.rmodel.parentPath, NPath.of(mFileInfo.rmodel.target), mFileInfo.rmodel.targetType, "");
        generateConfigDocument(mFileInfo, confFile, targetPathObj2.nameParts(NPathExtensionType.SMART).baseName(), targetPathObj.name());
    }

    private void generateConfigDocument(MFileInfo mFileInfo, MConf configElements, String baseName, String apiFileName) {
        if (NBlankable.isBlank(configElements.targetId)) {
            configElements.targetId = configElements.targetName;
        }
        mFileInfo.rmodel.vars.put("config.target", configElements.targetName);
        String documentVersion = mFileInfo.rmodel.model.getVersion();

        NPath newFile = mFileInfo.rmodel.parentPath.resolve(baseName + "-" + NoApiUtils.toValidFileName(configElements.targetId) + "-" + documentVersion + ".pdf");
        ConfigMarkdownGenerator mg = new ConfigMarkdownGenerator(session, msg);
        MdDocument md = mg.createMarkdown(mFileInfo, configElements, newFile.parent(), apiFileName, defaultAdocHeaders);
        NoApiUtils.writeAdoc(md, newFile, mFileInfo.rmodel.keep, mFileInfo.rmodel.targetType);
    }

}
