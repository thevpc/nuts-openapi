package net.thevpc.nuts.toolbox.noapi.model;

import net.thevpc.nuts.toolbox.noapi.NoapiMain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class NoapiCmdData {
    private String command;
    private String path;
    private String vars;
    private Map<String, String> varsMap = new HashMap<>();
    private String target;
    private boolean openAPI;
    private boolean keep;
    private OpenAPIFormat openAPIFormat;
    private String from;
    private String to;
    private String kind;
    private boolean condensed = true;
    private boolean force;
    private boolean merge;
    private boolean lock;
    private String lockFile;
    private boolean check;
    private boolean strict;
    private String output;
    private String config;
    private String title;
    private String version;
    private String documentId;
    private String securityScheme;
    private boolean includeHidden;
    private boolean dryRun;
    private final List<String> sources = new ArrayList<>();
    private final List<String> schemaSources = new ArrayList<>();
    private final List<String> includes = new ArrayList<>();
    private final List<String> excludes = new ArrayList<>();
    private final List<String> servers = new ArrayList<>();
    private final List<String> modules = new ArrayList<>();
    private final Map<String, List<String>> groups = new HashMap<>();
    private int limit;

    public String getCommand() {
        return command;
    }

    public NoapiCmdData setCommand(String command) {
        this.command = command;
        return this;
    }

    public String getPath() {
        return path;
    }

    public NoapiCmdData setPath(String path) {
        this.path = path;
        return this;
    }

    public String getVars() {
        return vars;
    }

    public NoapiCmdData setVars(String vars) {
        this.vars = vars;
        return this;
    }

    public Map<String, String> getVarsMap() {
        return varsMap;
    }

    public NoapiCmdData setVarsMap(Map<String, String> varsMap) {
        this.varsMap = varsMap;
        return this;
    }

    public String getTarget() {
        return target;
    }

    public NoapiCmdData setTarget(String target) {
        this.target = target;
        return this;
    }

    public boolean isOpenAPI() {
        return openAPI;
    }

    public NoapiCmdData setOpenAPI(boolean openAPI) {
        this.openAPI = openAPI;
        return this;
    }

    public boolean isKeep() {
        return keep;
    }

    public NoapiCmdData setKeep(boolean keep) {
        this.keep = keep;
        return this;
    }

    public OpenAPIFormat getOpenAPIFormat() {
        return openAPIFormat;
    }

    public NoapiCmdData setOpenAPIFormat(OpenAPIFormat openAPIFormat) {
        this.openAPIFormat = openAPIFormat;
        return this;
    }

    public String getFrom() {
        return from;
    }

    public NoapiCmdData setFrom(String from) {
        this.from = from;
        return this;
    }

    public String getTo() {
        return to;
    }

    public NoapiCmdData setTo(String to) {
        this.to = to;
        return this;
    }

    public String getKind() {
        return kind;
    }

    public NoapiCmdData setKind(String kind) {
        this.kind = kind;
        return this;
    }

    public boolean isCondensed() {
        return condensed;
    }

    public NoapiCmdData setCondensed(boolean condensed) {
        this.condensed = condensed;
        return this;
    }

    public boolean isForce() {
        return force;
    }

    public NoapiCmdData setForce(boolean force) {
        this.force = force;
        return this;
    }

    public boolean isMerge() {
        return merge;
    }

    public NoapiCmdData setMerge(boolean merge) {
        this.merge = merge;
        return this;
    }

    public boolean isLock() {
        return lock;
    }

    public NoapiCmdData setLock(boolean lock) {
        this.lock = lock;
        return this;
    }

    public String getLockFile() {
        return lockFile;
    }

    public NoapiCmdData setLockFile(String lockFile) {
        this.lockFile = lockFile;
        return this;
    }

    public boolean isCheck() {
        return check;
    }

    public NoapiCmdData setCheck(boolean check) {
        this.check = check;
        return this;
    }

    public boolean isStrict() {
        return strict;
    }

    public NoapiCmdData setStrict(boolean strict) {
        this.strict = strict;
        return this;
    }

    public String getOutput() {
        return output;
    }

    public NoapiCmdData setOutput(String output) {
        this.output = output;
        return this;
    }

    public String getConfig() {
        return config;
    }

    public NoapiCmdData setConfig(String config) {
        this.config = config;
        return this;
    }

    public String getTitle() {
        return title;
    }

    public NoapiCmdData setTitle(String title) {
        this.title = title;
        return this;
    }

    public String getVersion() {
        return version;
    }

    public NoapiCmdData setVersion(String version) {
        this.version = version;
        return this;
    }

    public String getDocumentId() {
        return documentId;
    }

    public NoapiCmdData setDocumentId(String documentId) {
        this.documentId = documentId;
        return this;
    }

    public String getSecurityScheme() {
        return securityScheme;
    }

    public NoapiCmdData setSecurityScheme(String securityScheme) {
        this.securityScheme = securityScheme;
        return this;
    }

    public boolean isIncludeHidden() {
        return includeHidden;
    }

    public NoapiCmdData setIncludeHidden(boolean includeHidden) {
        this.includeHidden = includeHidden;
        return this;
    }

    public boolean isDryRun() {
        return dryRun;
    }

    public NoapiCmdData setDryRun(boolean dryRun) {
        this.dryRun = dryRun;
        return this;
    }

    public List<String> getSources() {
        return sources;
    }

    public List<String> getSchemaSources() {
        return schemaSources;
    }

    public List<String> getIncludes() {
        return includes;
    }

    public List<String> getExcludes() {
        return excludes;
    }

    public List<String> getServers() {
        return servers;
    }

    public Map<String, List<String>> getGroups() {
        return groups;
    }

    public List<String> getModules() {
        return modules;
    }

    public int getLimit() {
        return limit;
    }

    public NoapiCmdData setLimit(int limit) {
        this.limit = limit;
        return this;
    }

    public NoapiCmdData addGroup(String name, String pattern) {
        if (name != null && pattern != null) {
            groups.computeIfAbsent(name, k -> new ArrayList<>()).add(pattern);
        }
        return this;
    }
}
