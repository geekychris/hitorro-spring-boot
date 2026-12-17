package com.hitorro.dms.api;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockPart;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SearchApiTest extends RenditionApiTestBase {
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static String word() {
        return "zq" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static byte[] docx(String text) throws Exception {
        try (XWPFDocument d = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            d.createParagraph().createRun().setText(text);
            d.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pdf(String text) throws Exception {
        try (PDDocument d = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            d.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            d.save(out);
            return out.toByteArray();
        }
    }

    private static MockPart bytes(String fileName, String mime, byte[] data) {
        MockPart p = new MockPart("file", fileName, data);
        p.getHeaders().setContentType(MediaType.parseMediaType(mime));
        return p;
    }

    /** A document of alice's with one uploaded file; returns its guid. */
    private String upload(String token, String title, String fileName, String mime, byte[] data) throws Exception {
        return uploadIn(token, title, null, fileName, mime, data);
    }

    private String uploadIn(String token, String title, String folderGuid, String fileName, String mime, byte[] data) throws Exception {
        String body = "{\"type\":\"document\",\"title\":\"" + title + "\"" + (folderGuid == null ? "" : ",\"container\":\"" + folderGuid + "\"") + "}";
        String guid = json(mvc.perform(post("/api/v1/objects").header("Authorization", bearer(token)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn()).get("guid").asString();
        mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/objects/" + guid + "/contents").part(bytes(fileName, mime, data))
                .header("Authorization", bearer(token))).andExpect(status().isCreated());
        return guid;
    }

    private JsonNode search(String token, String query) throws Exception {
        return json(mvc.perform(get("/api/v1/search?" + query).header("Authorization", bearer(token))).andExpect(status().isOk()).andReturn());
    }

    @Test
    void aWordOnlyInsideDocxPdfAndTxtFindsTheDocumentWithSnippetAndPath() throws Exception {
        String a = word(), b = word(), c = word();
        String folder = "sf" + UUID.randomUUID().toString().substring(0, 8);
        String folderGuid = json(mvc.perform(post("/api/v1/folders").header("Authorization", bearer(fixture.adminToken)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"path\":\"/" + folder + "\"}")).andExpect(status().isCreated()).andReturn()).get("guid").asString();
        String docx = uploadIn(fixture.adminToken, "Docx doc", folderGuid, "c.docx", DOCX, docx("The " + a + " clause applies"));
        String pdf = upload(fixture.aliceToken, "Pdf doc", "c.pdf", "application/pdf", pdf("The " + b + " clause applies"));
        String txt = upload(fixture.aliceToken, "Txt doc", "c.txt", "text/plain", ("The " + c + " clause applies").getBytes(StandardCharsets.UTF_8));

        JsonNode r = search(fixture.adminToken, "q=" + a);
        assertEquals(1, r.get("total").asInt());
        JsonNode hit = r.get("items").get(0);
        assertEquals(docx, hit.get("object").get("guid").asString());
        assertEquals("document", hit.get("object").get("type").asString());
        assertTrue(hit.get("snippet").asString().contains("<mark>" + a + "</mark>"), hit.get("snippet").asString());
        assertEquals("/" + folder, hit.get("path").asString());

        JsonNode rp = search(fixture.aliceToken, "q=" + b);
        assertEquals(pdf, rp.get("items").get(0).get("object").get("guid").asString());
        assertTrue(rp.get("items").get(0).get("snippet").asString().contains("<mark>" + b + "</mark>"));
        assertTrue(rp.get("items").get(0).get("path").isNull());
        assertEquals(txt, search(fixture.aliceToken, "q=" + c).get("items").get(0).get("object").get("guid").asString());
    }

    @Test
    void aCallerWhoCannotBrowseGetsNeitherTheHitNorTheCount() throws Exception {
        String w = word();
        String g = upload(fixture.aliceToken, "Alice only " + w, "s.txt", "text/plain", w.getBytes(StandardCharsets.UTF_8));
        JsonNode alice = search(fixture.aliceToken, "q=" + w);
        assertEquals(1, alice.get("total").asInt());
        assertEquals(g, alice.get("items").get(0).get("object").get("guid").asString());
        JsonNode bob = search(fixture.bobToken, "q=" + w);   // bob is in another realm
        assertEquals(0, bob.get("total").asInt());
        assertEquals(0, bob.get("items").size());
        assertFalse(mvc.perform(get("/api/v1/search?q=" + w).header("Authorization", bearer(fixture.bobToken))).andReturn().getResponse().getContentAsString().contains(g));
    }

    @Test
    void anonymousIsUnauthorizedAndABadTokenToo() throws Exception {
        mvc.perform(get("/api/v1/search?q=x")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/search?q=x").header("Authorization", bearer(fixture.revokedToken))).andExpect(status().isUnauthorized());
    }

    @Test
    void pageSizeSortTypeAndDateAreValidatedLikeListObjects() throws Exception {
        String t = bearer(fixture.aliceToken);
        mvc.perform(get("/api/v1/search?q=x&page=-1").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&size=0").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&sort=newest").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&type=spreadsheet").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&modifiedFrom=last-week").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&createdTo=2026-13-45").header("Authorization", t)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/search?q=x&folder=no-such-guid").header("Authorization", t)).andExpect(status().isNotFound());
        assertEquals(200, search(fixture.aliceToken, "q=x&size=100000").get("size").asInt(), "size is capped at the maximum");
        assertEquals(0, search(fixture.aliceToken, "q=x").get("page").asInt());
    }

    @Test
    void filtersNarrowAndCombineAndSortAndPageApply() throws Exception {
        String w = word();
        String pdf = upload(fixture.aliceToken, "bravo " + w, "p.pdf", "application/pdf", pdf(w));
        Thread.sleep(20);
        String txt = upload(fixture.aliceToken, "alpha " + w, "t.txt", "text/plain", w.getBytes(StandardCharsets.UTF_8));
        mvc.perform(put("/api/v1/objects/" + txt + "/labels/APPROVED").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().is2xxSuccessful());

        assertEquals(2, search(fixture.aliceToken, "q=" + w).get("total").asInt());
        assertEquals(pdf, search(fixture.aliceToken, "q=" + w + "&mime=application/pdf").get("items").get(0).get("object").get("guid").asString());
        assertEquals(1, search(fixture.aliceToken, "q=" + w + "&format=pdf").get("total").asInt());
        assertEquals(txt, search(fixture.aliceToken, "q=" + w + "&label=APPROVED").get("items").get(0).get("object").get("guid").asString());
        assertEquals(0, search(fixture.aliceToken, "q=" + w + "&label=APPROVED&format=pdf").get("total").asInt());
        assertEquals(0, search(fixture.aliceToken, "q=" + w + "&type=folder").get("total").asInt());
        assertEquals(2, search(fixture.aliceToken, "q=" + w + "&type=document&creator=alice").get("total").asInt());
        assertEquals(0, search(fixture.aliceToken, "q=" + w + "&creator=nobody").get("total").asInt());
        assertEquals(2, search(fixture.aliceToken, "q=" + w + "&modifiedFrom=2000-01-01&modifiedTo=2999-12-31").get("total").asInt());
        assertEquals(0, search(fixture.aliceToken, "q=" + w + "&modifiedTo=2000-01-01").get("total").asInt());
        assertEquals(2, search(fixture.aliceToken, "q=" + w + "&createdFrom=2000-01-01T00:00:00Z").get("total").asInt());

        JsonNode byTitle = search(fixture.aliceToken, "q=" + w + "&sort=title");
        assertEquals(txt, byTitle.get("items").get(0).get("object").get("guid").asString());
        JsonNode byModified = search(fixture.aliceToken, "q=" + w + "&sort=modified");
        assertEquals(txt, byModified.get("items").get(0).get("object").get("guid").asString());
        JsonNode page1 = search(fixture.aliceToken, "q=" + w + "&sort=title&size=1&page=1");
        assertEquals(2, page1.get("total").asInt());
        assertEquals(pdf, page1.get("items").get(0).get("object").get("guid").asString());
        assertEquals(1, page1.get("size").asInt());
    }

    @Test
    void checkedOutByFilters() throws Exception {
        String w = word();
        String g = upload(fixture.aliceToken, "locked " + w, "l.txt", "text/plain", w.getBytes(StandardCharsets.UTF_8));
        upload(fixture.aliceToken, "free " + w, "f.txt", "text/plain", w.getBytes(StandardCharsets.UTF_8));
        mvc.perform(post("/api/v1/objects/" + g + "/versions/checkout").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().is2xxSuccessful());
        JsonNode r = search(fixture.aliceToken, "q=" + w + "&checkedOutBy=alice");
        assertEquals(1, r.get("total").asInt());
        assertEquals(g, r.get("items").get(0).get("object").get("guid").asString());
    }

    @Test
    void listObjectsIsUnchanged() throws Exception {
        String w = word();
        upload(fixture.aliceToken, "listed " + w, "l.txt", "text/plain", "inside only".getBytes(StandardCharsets.UTF_8));
        JsonNode l = json(mvc.perform(get("/api/v1/objects?q=" + w).header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk()).andReturn());
        assertEquals(1, l.get("total").asInt());
        assertFalse(l.get("items").get(0).has("snippet"), "listObjects items are plain objects");
        assertEquals(0, json(mvc.perform(get("/api/v1/objects?q=inside").header("Authorization", bearer(fixture.aliceToken))).andExpect(status().isOk()).andReturn()).get("total").asInt(),
                "listObjects still matches titles only");
    }
}
