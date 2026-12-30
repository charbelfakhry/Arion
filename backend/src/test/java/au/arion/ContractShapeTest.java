package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** How {@link Contract} compares a response with its sample. */
class ContractShapeTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static JsonNode j(String s) {
        return JSON.readTree(s.replace('\'', '"'));
    }

    @Test
    void sameShapeWithDifferentValuesMatches() {
        assertThat(
                        Contract.differences(
                                j("{'id':1,'name':'a','tags':[{'x':1.5}],'ok':true}"),
                                j("{'id':9,'name':'b','tags':[{'x':2},{'x':3}],'ok':false}")))
                .isEmpty();
    }

    @Test
    void reportsNewGoneAndRetypedFieldsByPath() {
        assertThat(
                        Contract.differences(
                                j("{'a':1,'b':'x','c':{'d':true}}"),
                                j("{'a':'1','c':{'d':true,'e':2},'f':null}")))
                .containsExactly(
                        "$.a: was number, now text",
                        "$.b: gone",
                        "$.c.e: new field",
                        "$.f: new field");
    }

    @Test
    void checksEveryListItemAgainstTheSamplesFirst() {
        assertThat(Contract.differences(j("[{'a':1}]"), j("[{'a':1},{'b':1}]")))
                .containsExactly("$[1].a: gone", "$[1].b: new field");
    }

    @Test
    void nullIsCompatibleButAnEmptySampleListIsNot() {
        assertThat(Contract.differences(j("{'a':null}"), j("{'a':{'b':1}}"))).isEmpty();
        assertThat(Contract.differences(j("{'a':[]}"), j("{'a':[1]}")))
                .containsExactly("$.a: the sample's list is empty, so its items are unchecked");
    }
}
