/*
 * Copyright (c) 2006-2025 Chris Collins
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.hitorro.dms.api.v1;

import com.hitorro.base.objects.Content;
import com.hitorro.base.objects.ContentType;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.cache.ContentTypeCache;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.ApiExceptions.UnavailableException;
import com.hitorro.dms.api.v1.Dtos.ContentDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Files attached to objects: list, stream with HTTP Range, upload. Bytes are never held in memory: downloads are
 * copied from the store to the response and uploads from the request part into the store.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "contents")
public class ContentsController {
    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");
    private static final int Buffer = 64 * 1024;

    @GetMapping("/objects/{guid}/contents")
    @Operation(operationId = "listObjectContents", summary = "List the files of an object")
    public List<ContentDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        List<ContentDto> out = new ArrayList<>();
        for (Content c : o.getContents()) {
            out.add(toDto(c));
        }
        return out;
    }

    @PostMapping(value = "/objects/{guid}/contents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "uploadObjectContent", summary = "Upload a file", description = "multipart/form-data with the file in the part named file; "
            + "the part is streamed into the store. A file of the same name replaces the earlier one.")
    public ResponseEntity<ContentDto> upload(@PathVariable String guid, HttpServletRequest request) throws IOException, jakarta.servlet.ServletException {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (!session.canWrite(o)) {
            throw new ForbiddenException();
        }
        Part part = request.getPart("file");
        if (part == null) {
            throw new BadRequestException("a part named file is required");
        }
        String name = fileName(part);
        ContentType type = contentType(part.getContentType(), name);
        Content c;
        try (InputStream in = part.getInputStream()) {
            c = o.setContent(name, type, in, (com.hitorro.base.objects.Store) null);
        } catch (com.hitorro.util.io.StoreException e) {
            throw new UnavailableException("The content store could not take the file");
        }
        if (c == null) {
            throw new UnavailableException("No content store is available");
        }
        session.persist(c);
        session.saveOrUpdate(o);
        session.commit();
        return ResponseEntity.created(URI.create("/api/v1/contents/" + c.getId())).body(toDto(c));
    }

    @GetMapping("/contents/{id}")
    @Operation(operationId = "downloadContent", summary = "Download a file", description = "Supports a single byte range (Range: bytes=0-99): 206, or 416 when it is outside the file.")
    public void download(@PathVariable long id, HttpServletRequest request, HttpServletResponse response) throws IOException {
        DMSSession session = DmsSessionFilter.session(request);
        Content c = (Content) session.getSingleObjectById(Content.class, id);
        if (c == null || !session.canReadContent(c)) {
            // same answer for unknown and not visible
            throw new NotFoundException();
        }
        stream(session, c, request, response);
    }

    /** Sends a content the caller may read (the original or a rendition), with Range support. */
    static void stream(DMSSession session, Content c, HttpServletRequest request, HttpServletResponse response) throws IOException {
        long size = c.getContentSize();
        long start = 0;
        long end = size - 1;
        boolean partial = false;
        String range = request.getHeader(HttpHeaders.RANGE);
        if (range != null) {
            long[] r = parseRange(range, size);
            if (r == null) {
                response.setStatus(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE.value());
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + size);
                return;
            }
            if (r.length == 2) {
                start = r[0];
                end = r[1];
                partial = true;
            }
        }
        ContentType ct = c.getContentType();
        String mime = ct == null || ct.getMimeType() == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : ct.getMimeType();
        response.setContentType(mime);
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        response.setHeader(HttpHeaders.ETAG, "\"" + c.getId() + "-" + size + "\"");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, disposition(c.getOriginalFileName()));
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store");
        long length = size == 0 ? 0 : end - start + 1;
        if (partial) {
            response.setStatus(HttpStatus.PARTIAL_CONTENT.value());
            response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size);
        }
        response.setContentLengthLong(length);
        try (InputStream in = session.openContent(c)) {
            skipFully(in, start);
            copy(in, response.getOutputStream(), length);
        } catch (com.hitorro.util.io.StoreException e) {
            throw new UnavailableException("The content store could not be read");
        }
    }

    /**
     * Parse a Range header against a file size. Returns null when unsatisfiable (416), a 0 length array when the header
     * is one we ignore (serve everything), else {start, end}. Only one range is supported.
     */
    static long[] parseRange(String header, long size) {
        Matcher m = RANGE.matcher(header.trim());
        if (!m.matches() || (m.group(1).isEmpty() && m.group(2).isEmpty())) {
            return new long[0]; // malformed or multi-range: ignored, as the spec allows
        }
        try {
            long start;
            long end;
            if (m.group(1).isEmpty()) { // suffix: the last n bytes
                long n = Long.parseLong(m.group(2));
                if (n == 0 || size == 0) {
                    return null;
                }
                start = Math.max(0, size - n);
                end = size - 1;
            } else {
                start = Long.parseLong(m.group(1));
                end = m.group(2).isEmpty() ? size - 1 : Math.min(Long.parseLong(m.group(2)), size - 1);
                if (start >= size || start > end) {
                    return null;
                }
            }
            return new long[]{start, end};
        } catch (NumberFormatException e) {
            return new long[0];
        }
    }

    private static void skipFully(InputStream in, long n) throws IOException {
        long left = n;
        while (left > 0) {
            long s = in.skip(left);
            if (s <= 0) {
                if (in.read() < 0) {
                    return;
                }
                s = 1;
            }
            left -= s;
        }
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[Buffer];
        long left = length;
        while (left > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, left));
            if (r < 0) {
                break;
            }
            out.write(buf, 0, r);
            left -= r;
        }
        out.flush();
    }

    /** The file name from the part, with any path the client sent removed. */
    static String fileName(Part part) {
        String n = part.getSubmittedFileName();
        if (n == null || n.isBlank()) {
            throw new BadRequestException("the file part needs a file name");
        }
        n = n.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        if (n.isBlank() || n.equals("..") || n.equals(".")) {
            throw new BadRequestException("the file name is not valid");
        }
        return n;
    }

    static ContentType contentType(String declared, String name) {
        ContentTypeCache cache = ContentTypeCache.getCache();
        ContentType t = null;
        if (declared != null && !declared.isBlank()) {
            t = cache.getContentTypeByMimeType(declared.split(";")[0].trim());
        }
        return t != null ? t : cache.getTypeFromFileWithDefault(name);
    }

    private static String disposition(String name) {
        String safe = name == null ? "download" : name.replaceAll("[\\r\\n\"\\\\]", "_");
        String encoded = java.net.URLEncoder.encode(safe, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + safe.replaceAll("[^\\x20-\\x7E]", "_") + "\"; filename*=UTF-8''" + encoded;
    }

    private static ContentDto toDto(Content c) {
        ContentType ct = c.getContentType();
        return new ContentDto(c.getId() == null ? 0 : c.getId(), c.getOriginalFileName(), ct == null ? null : ct.getMimeType(),
                c.getContentSize(), created(c),
                "/api/v1/contents/" + c.getId());
    }

    /**
     * The basedms {@code Content} maps its creation date as a SQL DATE, so the database keeps only the day. The stored
     * file is written when the content is, so its modification time restores the time of day; it is used only when it
     * falls on the stored day (a file touched later, or an unreadable store, leaves the date at midnight).
     */
    static java.time.Instant created(Content c) {
        java.util.Date d = c.getCreationDate();
        if (d == null) {
            return null;
        }
        java.time.Instant day = java.time.Instant.ofEpochMilli(d.getTime());
        try {
            com.hitorro.util.basefile.fs.BaseFile<?, ?> f = c.getContentFile();
            if (f != null && f.exists()) {
                java.time.Instant m = java.time.Instant.ofEpochMilli(f.getModifiedTime());
                java.time.ZoneId zone = java.time.ZoneId.systemDefault();
                if (m.atZone(zone).toLocalDate().equals(day.atZone(zone).toLocalDate())) {
                    return m;
                }
            }
        } catch (RuntimeException e) {
            // keep the date
        }
        return day;
    }
}
