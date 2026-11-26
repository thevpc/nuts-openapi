# Source scanning (Spring → OpenAPI → PDF)

NoAPI can build an OpenAPI document from Java sources instead of (or on top of) a hand-written
document. The scanner is generic Spring MVC first; Swagger 2, OpenAPI 3 and protos/Kodor metadata
are optional enrichment.

The scanner never loads or executes the application. It parses sources with JavaParser (Java 8
runtime, Java 25 syntax) and emits a normal OpenAPI 3 tree that the existing `SwaggerStore` and PDF
pipeline consume.

## 1. Materialize with `noapi import`

```bash
noapi import <source-folder> \
  --config <scan-config.json|tson> \
  --output api.json \
  --json
```

Useful flags:

| Flag | Meaning |
|---|---|
| `--source <dir>` | add a source root (repeatable) |
| `--schema-source <dir>` | source root used only to resolve DTO types (controllers there are not scanned) |
| `--include <selector>` / `--exclude <selector>` | filters (repeatable) |
| `--group Name=<selector>` | group rule (repeatable) |
| `--title` / `--version` / `--document-id` | document metadata |
| `--security-scheme` | security scheme name (default `bearerAuth`) |
| `--server <url>` | server URL (repeatable) |
| `--json` / `--yaml` / `--tson` | output format |
| `--include-hidden` | include `@Hidden` / `@ApiIgnore` elements |
| `--dry-run` | scan without writing |
| `--force`, `--strict` | overwrite / fail on errors |
| `--merge` | keep manual edits and extra operations/schemas from an existing output |
| `--lock`, `--lock-file <path>` | write the resolved auto-scan document as a lock |
| `--check` | fail if the auto-scan result differs from the lock |

Example:

```bash
noapi import protos-modules/protos-modules-edu/edu-course-work \
  --output /tmp/edu-course-work.api.json \
  --json --force

noapi pdf /tmp/edu-course-work.api.json --keep
```

Protos modules are special-cased lightly: when a `protos-module.json` descriptor is found, its
name/version are used as defaults, and its `dependencies` are resolved to sibling modules as
schema sources. `protos-factory/core/infra` is added when present.

`noapi import --merge` is a conservative refresh:

- the scanned document supplies new operations and schemas;
- an existing operation/schema with the same key wins, preserving manual summaries, descriptions,
  examples, tags, security and extra operations;
- the scan `x-source` trace is added when the existing operation has none;
- removed source operations are kept, so a release snapshot is never silently truncated.

Without `--merge`, an existing output requires `--force` and is replaced.

## 2. Auto-import from a document

Put the scan declaration in the document. It is resolved at PDF generation time; the TSON/JSON file
is not modified.

```tson
@openapi("3.0.0")
info {
  title: "Edu Course Work API"
  version: "2.0.0.0"
}
apis {
  scan {
    sources: ["../../protos-modules/protos-modules-edu/edu-course-work"]
    include: ["folder:**/ws-rest/src/main/java/**"]
    groups {
      "Course Work": ["class:EduCourseWorkWS"]
    }
  }
}
```

Then:

```bash
noapi pdf docs/edu-course-work.api.tson
```

Hand-written operations, schemas and `info` win over scanned ones. Scanned operations/schemas fill
the gaps.

### Lock and drift check

For reproducible releases, materialize the resolved scan:

```bash
noapi pdf docs/api.tson --lock --lock-file docs/api.lock.json
```

Then fail a build if the source scan drifted from that snapshot:

```bash
noapi pdf docs/api.tson --check --lock-file docs/api.lock.json
```

- `--lock` writes the resolved document after scanning and merging, then generates normally.
- `--check` compares the resolved document with the lock and fails on any difference; it does not
  write the lock.
- Without `--lock-file`, the default is `<document-base>.lock.json` next to the source document.
- A scan `lock` / `lock-file` config key can provide the default path.
- Sorting/canonicalization is applied before comparison, so equivalent JSON/TSON layouts compare
  equal.

## 3. Scan configuration

`ScanConfig.read` accepts a document with any of these keys (at the root or inside `scan`):

```json
{
  "sources": ["path/to/module"],
  "schema-sources": ["path/to/shared"],
  "include": ["package:com.example.**"],
  "exclude": ["annotation:com.example.Internal"],
  "groups": {
    "Billing": ["class:BillingController"],
    "Admin": ["package:com.example.admin.**"]
  },
  "info": {"title": "My API", "version": "1.0.0"},
  "servers": ["https://api.example.com"],
  "security-scheme": "bearerAuth",
  "include-hidden": false,
  "text": {
    "company": "Acme"
  },
  "overrides": {
    "BillingController.addInvoice": {
      "summary": "Creates an invoice for ${company}.",
      "description": "Shared wording lives here.",
      "group": "Billing"
    },
    "POST /billing/invoices": {
      "description": "Matches by HTTP verb and path."
    }
  }
}
```

`text` values are substituted in generated summaries/descriptions (`${key}`). `overrides` are
matched by operationId, `Class.method`, `Class#method`, `METHOD /path` or `/path`. A
`"hidden": true` override removes the operation.

### Selectors

| Selector | Meaning |
|---|---|
| `package:` | Java package glob |
| `class:` | simple or fully qualified class name |
| `method:` | Java method name |
| `path:` | final REST path |
| `folder:` | source file path |
| `annotation:` | annotation simple or fully qualified name |
| `group:` | assigned group name |

Plain patterns match class, method, folder and path. `*` does not cross `/`; `**` does.

### Groups in the PDF

Operations carrying an OpenAPI tag are rendered under a `== <group>` PDF section. The tag
`description` becomes the group introduction, and the API paths overview lists each group with its
operation count. The first tag of an operation is its PDF group; untagged operations go to `Other`
when other operations are tagged. Sources for the tag are `@NoApiGroup`, `@Tag` / `@Tags`,
`@Api(tags=...)`, `@UIPath`, `@TypeScriptService`, or a scan-config `groups` rule.

## 4. Supported annotations

### Spring MVC

`@RestController`, `@Controller`, `@RequestMapping`, `@GetMapping`, `@PostMapping`, `@PutMapping`,
`@DeleteMapping`, `@PatchMapping`, `@PathVariable`, `@RequestParam`, `@RequestHeader`,
`@CookieValue`, `@RequestBody`, `@RequestPart`, `@ModelAttribute`, `@Valid` / `@Validated`,
`@ResponseStatus`.

### Swagger 2 (`io.swagger.annotations`)

`@Api`, `@ApiOperation`, `@ApiParam`, `@ApiModel`, `@ApiModelProperty`, `@ApiResponse(s)`,
`@ApiImplicitParam(s)`, `@ApiIgnore`.

### OpenAPI 3 (`io.swagger.v3.oas.annotations`)

`@Operation`, `@Parameter` / `@Parameters` (on parameters and on methods), `@RequestBody`, `@Schema`,
`@Tag`, `@ApiResponse`, `@Hidden`, `@SecurityRequirement`, `@SecurityScheme`.

### NoAPI annotations (`net.thevpc.noapi:noapi-annotations`)

Optional, zero-dependency annotations for projects that want in-source documentation control:

| Annotation | Target | Meaning |
|---|---|---|
| `@NoApiGroup("...")` | type, method | group / OpenAPI tag |
| `@NoApiDoc(summary, description, hidden)` | type, method, field, parameter | explicit docs |
| `@NoApiIgnore` | type, method, field, parameter | exclude |
| `@NoApiParam(description, example, required)` | parameter | parameter docs |
| `@NoApiExample("...")` | type, method, field, parameter | example value |
| `@NoApiName("...")` | type, field | schema/property name |

```xml
<dependency>
  <groupId>net.thevpc.noapi</groupId>
  <artifactId>noapi-annotations</artifactId>
  <version>1.2.0.0</version>
</dependency>
```

### Protos

`@TypeScriptService`, `@TypeScriptAuthorized`, `@TypeScriptIgnore`, `@AppModuleWS`,
`@AppFacadeWS`, `@GeneratorDiscard`, `@UIPath`, `@NonNull`, `@InternalField`, `@NotStoredInDB`.
They are detected by fully qualified name; no protos jar is required.

## 5. Documentation precedence

1. config overrides,
2. explicit controller annotations (Swagger/OpenAPI, `@NoApi*`),
3. service-api method annotations and Javadoc,
4. service-impl / business method annotations and Javadoc,
5. Kodor sidecar generated docs,
6. Javadoc on the controller/DTO,
7. naming conventions (`add…`, `find…ById`, `update…`, `remove…`),
8. humanized identifiers.

### Service-api / service-impl promotion

A generated WS controller is usually documented on its hand-written service side. The scanner
resolves the service type from:

- `@AppModuleWS(...)` / `@AppFacadeWS(...)` class literals,
- `@TypeScriptService("Name")` (tries `Name`, `NameModule`, `NameFacade`),
- `@Autowired` fields whose type is an indexed interface/class.

It then matches each controller method by **name, arity and parameter type names** and promotes:

- `@NoApiDoc` and Javadoc (`summary`, `description`, `@param`, `@return`),
- `@NoApiParam` / `@NoApiExample` (description + example by parameter name or position),
- `@NoApiGroup` on the service method or class,
- `@NoApiIgnore` / `@NoApiDoc(hidden = true)` (the operation is not emitted),
- `@Deprecated`.

Implementation classes implementing the service interface and their `@Autowired` business/service
fields are searched too, so a hand-written `*Business` method can document a generated controller
endpoint:

```java
// service-impl
/** Creates a new course work. */
@NoApiDoc(summary = "Creates a new Course Work.")
public EduCourseWork addCourseWork(
        @NoApiParam(description = "The course work to create.") EduCourseWork value) { ... }
```

The generated `EduCourseWorkWS.addCourseWork` picks this up without any annotation on the generated
class. Explicit annotations on the controller still win over service-side annotations.

Service metadata is read from Java sources and from binary service jars/class directories (ASM).
In a binary jar only annotation-based documentation is available — `@NoApiDoc`, `@NoApiParam`,
`@NoApiExample`, `@NoApiGroup`, `@NoApiIgnore`, `@Deprecated` — because class files do not retain
Javadoc. Use a sources jar or a Kodor sidecar when Javadoc/generated prose is needed.

```bash
# source controller + binary service jar
noapi import src/main/java \
  --schema-source build/libs/my-service.jar \
  --output api.json --json
```

## 6. Kodor sidecar

Kodor generated controllers can ship a sidecar at
`ws-rest/src/main/resources/META-INF/noapi/<Controller>.api.json` (or in
`target/generated-sources/noapi`). NoAPI reads it as an overlay: Spring remains the routing truth;
the sidecar supplies operation kind/entity/status/group/security/docs.

```json
{
  "format": "noapi-kodor/1",
  "controller": {
    "class": "EduCourseWorkWS",
    "group": "Course Work",
    "security": "authorized"
  },
  "operations": [{
    "operationId": "EduCourseWorkWS.addCourseWork",
    "javaMethod": "addCourseWork",
    "httpMethod": "POST",
    "path": "/course-work",
    "kind": "CREATED",
    "entity": "EduCourseWork",
    "status": 201,
    "summary": "Creates a new Course Work.",
    "params": [{"name": "value", "in": "body", "description": "The course work to create."}]
  }]
}
```

Spring mappings remain the routing truth; the sidecar enriches operation semantics and docs. A
sidecar can also describe an operation when only a binary jar (with no sources) is available.

## 7. One PDF per module

```bash
noapi batch <root-containing-modules> \
  --config noapi.common.tson \
  --output docs/api \
  --module 'edu-*' \
  --limit 10 \
  --keep
```

The batch command discovers `protos-module.json` descriptors, keeps only modules containing a
`ws-rest` layer, materializes `<id>.api.json`, and generates a PDF per module under
`<output>/<id>/dist-version-<version>/`.

## 8. Protos regression fixtures

The real protos integration tests are disabled by default:

```bash
# structural manifests for edu-course-work, fiscal-declarations, edu-timetabling
mvn -Pprotos-it -pl noapi test

# another checkout
mvn -Pprotos-it -Dprotos.root=/path/to/protos -pl noapi test

# refresh the committed manifest fixtures
mvn -Pprotos-it -Dnoapi.update.protos.manifests=true -pl noapi test

# also generate one PDF per selected module (slow)
mvn -Pprotos-it -Dprotos.pdf=true -pl noapi test
```

The manifests live in `noapi/src/test/resources/protos/` and record the operation IDs,
verb/path pairs and schema names, which is enough to catch accidental mapping/schema regressions
without freezing every description byte.

## 9. Current limitations

- Source folders, source jars and binary service jars are supported. A binary service jar contributes
  service-side annotations, but not Javadoc; binary controllers are not decompiled. Provide the
  `-sources.jar` or a Kodor sidecar when full source-level documentation is needed.
- `allOf`/`oneOf`/`anyOf` from `@Schema` are not fully rendered by the PDF parser; inheritance is
  flattened for normal Java DTOs.
- Global `@Server` scanning is not implemented; use the scan config `servers` for now.
- Complex `@Parameter` schemas (`oneOf`/`anyOf`) and `@Content`/`@ExampleObject` trees are not fully
  expanded yet.
- Kodor sidecars are optional; the generic Spring + Swagger/Javadoc path works without them.
