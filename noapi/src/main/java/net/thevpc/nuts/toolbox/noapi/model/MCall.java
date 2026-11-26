package net.thevpc.nuts.toolbox.noapi.model;

import java.util.ArrayList;
import java.util.List;

public class MCall {
    public String method;
    public String summary;
    public String description;
    /**
     * Operation-level {@code enabled} extension (used by the condensed TSON form, where a
     * path-level {@code enabled} is pushed down to each operation). {@code null} when absent.
     */
    public String enabled;
    /**
     * True when the operation is marked {@code deprecated} (OpenAPI Operation Object flag), or when
     * its path item is (the NoAPI extension pushes a path-level {@code @deprecated} down).
     */
    public boolean deprecated;
    /** OpenAPI tags of the operation; the first non-blank tag is used as the PDF group. */
    public List<String> tags = new ArrayList<>();
    public List<MParam> headerParameters;
    public List<MParam> queryParameters;
    public List<MParam> pathParameters;
    public RequestBody requestBody;
    public List<Response> responses;

    public static class Response {
        public String code;
        public String description;
        public List<Content> contents;
    }
    public static class Content {
        public String contentType;
        public TypeInfo type;
        public String typeName;
        public List<MExample> examples=new ArrayList<>();
        public String description;

        public String getContentType() {
            return contentType;
        }

        public Content setContentType(String contentType) {
            this.contentType = contentType;
            return this;
        }

        public TypeInfo getType() {
            return type;
        }

        public Content setType(TypeInfo types) {
            this.type = types;
            return this;
        }

        public String getTypeName() {
            return typeName;
        }

        public Content setTypeName(String typeName) {
            this.typeName = typeName;
            return this;
        }

        public List<MExample> getExamples() {
            return examples;
        }

        public Content setExamples(List<MExample> examples) {
            this.examples = examples;
            return this;
        }

        public String getDescription() {
            return description;
        }

        public Content setDescription(String description) {
            this.description = description;
            return this;
        }
    }
    public static class RequestBody{
        public boolean required;
        public String description;
        public List<Content> contents;
    }
}
