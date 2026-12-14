package com.contactcenter.domain.voicebot.elevenlabs;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-338: scalanie collected_data na etapie VOICEBOT")
class CollectedDataMergeTest {

    private static Map<String, Object> patch(Map<String, ?> data) {
        return Map.of("collected_data", data);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> metadata) {
        return (Map<String, Object>) metadata.get("collected_data");
    }

    private static Map<String, Object> numbered(String prefix, int count) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            result.put(prefix + i, "v");
        }
        return result;
    }

    @Test
    @DisplayName("pusty patch niczego nie kasuje, inne klucze metadanych zostaja")
    void emptyPatchKeepsEverything() {
        Map<String, Object> current = Map.of("conversation_id", "c1", "collected_data", Map.of("a", "1"));

        CollectedDataMerge.Result result = CollectedDataMerge.merge(current, patch(Map.of()), false, Set.of());

        assertThat(result.metadata()).isEqualTo(current);
        assertThat(result.omitted()).isZero();
    }

    @Test
    @DisplayName("save_data nie nadpisuje klucza escalate (dowolna pisownia), escalate nadpisuje save_data i zapisuje swoja")
    void precedenceAndCase() {
        Map<String, Object> saved = CollectedDataMerge
                .merge(Map.of(), patch(Map.of("numer", "s")), false, Set.of()).metadata();
        Map<String, Object> escalated = CollectedDataMerge
                .merge(saved, patch(Map.of("Numer", "e")), true, Set.of()).metadata();

        Map<String, Object> result = CollectedDataMerge
                .merge(escalated, patch(Map.of("NUMER", "s2")), false, Set.of()).metadata();

        assertThat(result.get("collected_data")).isEqualTo(Map.of("Numer", "e"));
        assertThat(result.get("escalate_keys")).isEqualTo(List.of("numer"));
    }

    @Test
    @DisplayName("limit: obce klucze do 20, zadeklarowane i escalate do 40; istniejace nigdy nie wypadaja")
    void limits() {
        Map<String, Object> full = CollectedDataMerge
                .merge(Map.of(), patch(numbered("x", 22)), false, Set.of()).metadata();
        assertThat(data(full)).hasSize(20);

        CollectedDataMerge.Result declared = CollectedDataMerge
                .merge(full, patch(Map.of("inny", "1", "numer", "2")), false, Set.of("numer"));
        assertThat(declared.omitted()).isEqualTo(1);
        assertThat(data(declared.metadata())).hasSize(21).containsKeys("numer", "x0");

        CollectedDataMerge.Result escalate = CollectedDataMerge
                .merge(declared.metadata(), patch(numbered("e", 25)), true, Set.of());
        assertThat(data(escalate.metadata())).hasSize(40);
        assertThat(escalate.omitted()).isEqualTo(6);
    }
}
