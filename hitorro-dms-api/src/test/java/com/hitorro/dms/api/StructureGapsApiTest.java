package com.hitorro.dms.api;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HITORRO-92, gaps G14 (list the assemblies), G15 (reorder and rebind) and G16 (read the binding back). */
class StructureGapsApiTest extends RenditionApiTestBase {
    private String alice() {
        return bearer(fixture.aliceToken);
    }

    private long addChild(String parent, String child, String body) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/objects/" + parent + "/children").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content(body == null ? "{\"childGuid\":\"" + child + "\"}" : body)).andExpect(status().isCreated()).andReturn();
        return json(r).get("containmentId").asLong();
    }

    private List<Long> order(String parent) throws Exception {
        JsonNode l = json(mvc.perform(get("/api/v1/objects/" + parent + "/children").header("Authorization", alice())).andExpect(status().isOk()).andReturn());
        List<Long> out = new ArrayList<>();
        for (JsonNode n : l) {
            out.add(n.get("containmentId").asLong());
        }
        return out;
    }

    private MvcResult patchChild(String parent, long row, String body, int expected) throws Exception {
        return mvc.perform(patch("/api/v1/objects/" + parent + "/children/" + row).header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().is(expected)).andReturn();
    }

    @Test
    void listAssembliesNewestFirst() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        addChild(book, document(fixture.aliceToken, "Chapter"), null);
        String first = json(mvc.perform(post("/api/v1/assemblies").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rootGuid\":\"" + book + "\",\"name\":\"first\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        String second = json(mvc.perform(post("/api/v1/assemblies").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rootGuid\":\"" + book + "\",\"name\":\"second\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        mvc.perform(get("/api/v1/objects/" + book + "/assemblies").header("Authorization", alice())).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2)).andExpect(jsonPath("$[0].guid").value(second)).andExpect(jsonPath("$[1].guid").value(first))
                .andExpect(jsonPath("$[0].name").value("second")).andExpect(jsonPath("$[0].rootGuid").value(book)).andExpect(jsonPath("$[0].frozen").value(true))
                .andExpect(jsonPath("$[0].root").doesNotExist());
        String other = document(fixture.aliceToken, "No assemblies");
        mvc.perform(get("/api/v1/objects/" + other + "/assemblies").header("Authorization", alice())).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/objects/" + book + "/assemblies").header("Authorization", bearer(fixture.bobToken))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/nope:does-not-exist/assemblies").header("Authorization", alice())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/objects/" + book + "/assemblies")).andExpect(status().isUnauthorized());
    }

    @Test
    void reorderAChildToFirstLastAndAfter() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        long a = addChild(book, document(fixture.aliceToken, "A"), null);
        long b = addChild(book, document(fixture.aliceToken, "B"), null);
        long c = addChild(book, document(fixture.aliceToken, "C"), null);
        assertEquals(List.of(a, b, c), order(book));
        patchChild(book, c, "{\"position\":\"first\"}", 200);
        assertEquals(List.of(c, a, b), order(book));
        patchChild(book, c, "{\"position\":\"last\"}", 200);
        assertEquals(List.of(a, b, c), order(book));
        patchChild(book, a, "{\"position\":\"after:" + b + "\"}", 200);
        assertEquals(List.of(b, a, c), order(book));
        patchChild(book, a, "{\"position\":\"sideways\"}", 400);
    }

    @Test
    void bulkReorderNeedsAPermutation() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        long a = addChild(book, document(fixture.aliceToken, "A"), null);
        long b = addChild(book, document(fixture.aliceToken, "B"), null);
        long c = addChild(book, document(fixture.aliceToken, "C"), null);
        mvc.perform(put("/api/v1/objects/" + book + "/children/order").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"containmentIds\":[" + c + "," + a + "," + b + "]}")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].containmentId").value(c)).andExpect(jsonPath("$[2].containmentId").value(b));
        assertEquals(List.of(c, a, b), order(book));
        for (String bad : List.of("[" + a + "," + b + "]", "[" + a + "," + a + "," + b + "]", "[" + a + "," + b + "," + c + ",999999999]", "[" + a + "," + b + ",999999999]", "null")) {
            mvc.perform(put("/api/v1/objects/" + book + "/children/order").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"containmentIds\":" + bad + "}")).andExpect(status().isBadRequest());
        }
        assertEquals(List.of(c, a, b), order(book), "a refused order changes nothing");
        mvc.perform(put("/api/v1/objects/" + book + "/children/order").header("Authorization", bearer(fixture.bobToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"containmentIds\":[]}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/objects/" + book + "/children/order").contentType(MediaType.APPLICATION_JSON).content("{\"containmentIds\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rebindInPlaceToLabelVersionAndBackToCurrent() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String chapter = document(fixture.aliceToken, "Chapter");
        long row = addChild(book, chapter, null);
        mvc.perform(put("/api/v1/objects/" + chapter + "/labels/APPROVED").header("Authorization", alice())).andExpect(status().is2xxSuccessful());
        mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", alice())).andExpect(jsonPath("$.children[0].bindingKind").value("current"))
                .andExpect(jsonPath("$.children[0].bindingLabel").doesNotExist()).andExpect(jsonPath("$.children[0].boundVersionGuid").doesNotExist());
        patchChild(book, row, "{\"bindingKind\":\"label\",\"bindingLabel\":\"APPROVED\"}", 200);
        mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", alice())).andExpect(jsonPath("$.children[0].containmentId").value(row))
                .andExpect(jsonPath("$.children[0].bindingKind").value("label")).andExpect(jsonPath("$.children[0].bindingLabel").value("APPROVED"))
                .andExpect(jsonPath("$.children[0].state").value("resolved")).andExpect(jsonPath("$.children[0].guid").value(chapter));
        patchChild(book, row, "{\"bindingKind\":\"version\",\"boundVersionGuid\":\"" + chapter + "\"}", 200);
        mvc.perform(get("/api/v1/objects/" + book + "/children").header("Authorization", alice())).andExpect(jsonPath("$[0].bindingKind").value("version"))
                .andExpect(jsonPath("$[0].boundVersionGuid").value(chapter)).andExpect(jsonPath("$[0].bindingLabel").doesNotExist());
        patchChild(book, row, "{\"bindingKind\":\"current\"}", 200);
        mvc.perform(get("/api/v1/objects/" + book + "/children").header("Authorization", alice())).andExpect(jsonPath("$[0].bindingKind").value("current"))
                .andExpect(jsonPath("$[0].boundVersionGuid").doesNotExist());
        // the label is enough to say it, and position and binding can go together
        long other = addChild(book, document(fixture.aliceToken, "Other"), null);
        patchChild(book, other, "{\"bindingLabel\":\"APPROVED\",\"position\":\"first\"}", 200);
        assertEquals(List.of(other, row), order(book));
        assertEquals(1, order(book).stream().filter(x -> x == row).count(), "the row kept its id");
        // refused input
        patchChild(book, row, "{}", 400);
        patchChild(book, row, "{\"bindingKind\":\"label\"}", 400);
        patchChild(book, row, "{\"bindingKind\":\"current\",\"bindingLabel\":\"APPROVED\"}", 400);
        patchChild(book, row, "{\"bindingKind\":\"version\",\"bindingLabel\":\"APPROVED\"}", 400);
        patchChild(book, row, "{\"bindingKind\":\"sideways\"}", 400);
        patchChild(book, row, "{\"bindingKind\":\"label\",\"bindingLabel\":\"not a label!\"}", 400);
        patchChild(book, row, "{\"bindingKind\":\"version\",\"boundVersionGuid\":\"nope:does-not-exist\"}", 404);
    }

    @Test
    void aRebindThatMakesACycleIs409() throws Exception {
        String parent = document(fixture.aliceToken, "P");
        String x1 = document(fixture.aliceToken, "X");
        addChild(x1, parent, null);   // the first version of X contains P
        String x2 = json(mvc.perform(post("/api/v1/objects/" + x1 + "/versions").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"minor\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        for (long inherited : order(x2)) {   // the new version does not
            mvc.perform(delete("/api/v1/objects/" + x2 + "/children").param("containmentId", String.valueOf(inherited)).header("Authorization", alice()))
                    .andExpect(status().isNoContent());
        }
        long row = addChild(parent, x1, null);   // P contains the head of X (no P in it): allowed
        patchChild(parent, row, "{\"bindingKind\":\"version\",\"boundVersionGuid\":\"" + x1 + "\"}", 409);
        mvc.perform(get("/api/v1/objects/" + parent + "/children").header("Authorization", alice())).andExpect(jsonPath("$[0].bindingKind").value("current"));
    }

    @Test
    void editingNeedsVersionOnTheParentAndAKnownRow() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        long row = addChild(book, document(fixture.aliceToken, "Chapter"), null);
        patchChild(book, 987654321L, "{\"position\":\"first\"}", 404);
        mvc.perform(patch("/api/v1/objects/" + book + "/children/" + row).header("Authorization", bearer(fixture.bobToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"position\":\"first\"}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/objects/" + book + "/children/" + row).contentType(MediaType.APPLICATION_JSON).content("{\"position\":\"first\"}"))
                .andExpect(status().isUnauthorized());
        makeReadOnly(book);
        patchChild(book, row, "{\"position\":\"first\"}", 403);
        mvc.perform(put("/api/v1/objects/" + book + "/children/order").header("Authorization", alice()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"containmentIds\":[" + row + "]}")).andExpect(status().isForbidden());
    }

    @Test
    void theStructureReadReturnsTheBindingOfEachChildAndAHiddenNodeNone() throws Exception {
        String book = document(fixture.aliceToken, "Book");
        String late = document(fixture.aliceToken, "Late");
        String fixed = document(fixture.aliceToken, "Fixed");
        String secret = document(fixture.adminToken, "Secret");
        addChild(book, late, null);
        addChild(book, fixed, "{\"childGuid\":\"" + fixed + "\",\"boundVersionGuid\":\"" + fixed + "\"}");
        mvc.perform(post("/api/v1/objects/" + book + "/children").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"childGuid\":\"" + secret + "\",\"bindingLabel\":\"CURRENT\"}")).andExpect(status().isCreated());
        for (String path : List.of("/structure", "/children")) {
            MvcResult r = mvc.perform(get("/api/v1/objects/" + book + path).header("Authorization", alice())).andExpect(status().isOk()).andReturn();
            JsonNode n = json(r);
            JsonNode kids = n.has("children") ? n.get("children") : n;
            assertEquals("current", kids.get(0).get("bindingKind").asString(), path);
            assertEquals("version", kids.get(1).get("bindingKind").asString(), path);
            assertEquals(fixed, kids.get(1).get("boundVersionGuid").asString(), path);
            assertEquals("hidden", kids.get(2).get("state").asString(), path);
            assertFalse(kids.get(2).has("bindingKind") || kids.get(2).has("bindingLabel") || kids.get(2).has("boundVersionGuid"), path);
        }
        mvc.perform(get("/api/v1/objects/" + book + "/structure").header("Authorization", alice())).andExpect(jsonPath("$.bindingKind").doesNotExist());
    }
}
