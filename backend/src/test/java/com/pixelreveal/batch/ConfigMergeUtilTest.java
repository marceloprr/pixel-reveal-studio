package com.pixelreveal.batch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConfigMergeUtilTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode json(String s) throws Exception {
        return mapper.readTree(s);
    }

    @Test
    void laterLayersOverrideEarlierOnes() throws Exception {
        JsonNode merged = ConfigMergeUtil.mergeAll(
                json("{\"a\":1,\"b\":\"defaults\"}"),
                json("{\"b\":\"project\"}"),
                json("{\"b\":\"language\",\"c\":true}"));
        assertEquals(1, merged.get("a").asInt());
        assertEquals("language", merged.get("b").asText());
        assertTrue(merged.get("c").asBoolean());
    }

    @Test
    void nestedObjectsMergeRecursively() throws Exception {
        JsonNode merged = ConfigMergeUtil.mergeAll(
                json("{\"audio\":{\"soundtrack\":{\"enabled\":true,\"volume\":0.2},\"painting\":{\"volume\":0.65}}}"),
                json("{\"audio\":{\"soundtrack\":{\"volume\":0.1}}}"));
        assertEquals(0.1, merged.at("/audio/soundtrack/volume").asDouble());
        assertTrue(merged.at("/audio/soundtrack/enabled").asBoolean());
        assertEquals(0.65, merged.at("/audio/painting/volume").asDouble());
    }

    @Test
    void arraysReplaceInsteadOfConcatenating() throws Exception {
        JsonNode merged = ConfigMergeUtil.mergeAll(
                json("{\"languages\":[\"en-US\",\"pt-BR\"],\"clues\":[\"a\",\"b\",\"c\"]}"),
                json("{\"languages\":[\"pt-BR\"]}"));
        assertEquals(1, merged.get("languages").size());
        assertEquals("pt-BR", merged.get("languages").get(0).asText());
        assertEquals(3, merged.get("clues").size());
    }

    @Test
    void nullsAndMissingLayersAreIgnored() throws Exception {
        JsonNode merged = ConfigMergeUtil.mergeAll(
                json("{\"a\":1,\"nested\":{\"x\":1}}"),
                null,
                json("{\"a\":null,\"nested\":null,\"b\":2}"),
                mapper.nullNode());
        assertEquals(1, merged.get("a").asInt());
        assertEquals(1, merged.at("/nested/x").asInt());
        assertEquals(2, merged.get("b").asInt());
    }

    @Test
    void scalarReplacesObjectAndObjectReplacesScalar() throws Exception {
        JsonNode merged = ConfigMergeUtil.mergeAll(
                json("{\"a\":{\"x\":1},\"b\":5}"),
                json("{\"a\":7,\"b\":{\"y\":2}}"));
        assertEquals(7, merged.get("a").asInt());
        assertEquals(2, merged.at("/b/y").asInt());
    }

    @Test
    void inputsAreNeverMutated() throws Exception {
        JsonNode defaults = json("{\"video\":{\"fps\":30},\"list\":[1]}");
        JsonNode project = json("{\"video\":{\"fps\":24}}");
        var merged = ConfigMergeUtil.mergeAll(defaults, project);
        merged.with("video").put("fps", 60);
        ((com.fasterxml.jackson.databind.node.ArrayNode) merged.get("list")).add(2);
        assertEquals(30, defaults.at("/video/fps").asInt());
        assertEquals(24, project.at("/video/fps").asInt());
        assertEquals(1, defaults.get("list").size());
    }
}
