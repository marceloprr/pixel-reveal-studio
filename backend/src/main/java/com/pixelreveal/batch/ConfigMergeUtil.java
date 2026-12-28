package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Iterator;
import java.util.Map;

/**
 * Deep-merge of JSON config layers (defaults ← project ← language overrides).
 * Objects merge recursively, arrays and scalars replace, null / missing values are ignored.
 */
public final class ConfigMergeUtil {
    private ConfigMergeUtil() {}

    /** Merge layers left to right; later layers win. Result is always a fresh object (inputs untouched). */
    public static ObjectNode mergeAll(JsonNode... layers) {
        ObjectNode result = JsonNodeFactory.instance.objectNode();
        if (layers == null) return result;
        for (JsonNode layer : layers) {
            if (layer == null || !layer.isObject()) continue;
            mergeInto(result, layer);
        }
        return result;
    }

    public static ObjectNode merge(JsonNode base, JsonNode overlay) {
        return mergeAll(base, overlay);
    }

    private static void mergeInto(ObjectNode target, JsonNode overlay) {
        Iterator<Map.Entry<String, JsonNode>> fields = overlay.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            String key = e.getKey();
            JsonNode value = e.getValue();
            if (value == null || value.isNull() || value.isMissingNode()) continue;
            JsonNode existing = target.get(key);
            if (value.isObject() && existing != null && existing.isObject()) {
                mergeInto((ObjectNode) existing, value);
            } else if (value.isObject()) {
                ObjectNode copy = JsonNodeFactory.instance.objectNode();
                mergeInto(copy, value);
                target.set(key, copy);
            } else {
                target.set(key, value.deepCopy());
            }
        }
    }
}
