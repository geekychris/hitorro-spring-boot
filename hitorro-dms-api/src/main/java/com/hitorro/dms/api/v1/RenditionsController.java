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
import com.hitorro.basedms.exceptions.AccessDeniedException;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.ErrorDto;
import com.hitorro.dms.api.v1.Dtos.RenditionStatusDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.ApiExceptions.UnavailableException;
import com.hitorro.dms.api.v1.Dtos.RenditionDto;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Renditions on demand. The caller needs what reading the original content needs (the same check, so a rendition is
 * never more readable than its original). A rendition that is ready is streamed like any content (Range supported);
 * one that is not is queued once and answered 202 until it is ready.
 */
@RestController
@RequestMapping("/api/v1/contents/{id}/renditions")
@Tag(name = "contents")
public class RenditionsController {
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_.\\-]{1,64}");
    private static final Pattern MODIFIER = Pattern.compile("[A-Za-z0-9_]{1,40}");
    private static final String TransformSuffix = ":transform";

    @GetMapping
    @Operation(operationId = "listContentRenditions", summary = "The renditions of a file", description = "The primary (the uploaded file, primary=true) first, then every attached "
            + "(origin=uploaded) or generated (origin=transformed) rendition, with pending and failed ones and their status. Needs read on the file; 404 when it is unknown or unreadable.")
    public List<RenditionDto> list(@PathVariable long id, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        try {
            List<RenditionDto> out = new ArrayList<>();
            for (RenditionService.RenditionInfo i : RenditionService.listRenditions(session, id)) {
                out.add(dto(session, i));
            }
            return out;
        } catch (AccessDeniedException | IllegalArgumentException e) {
            throw new NotFoundException();
        }
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "attachContentRendition", summary = "Attach a rendition you made", description = "multipart/form-data with the file in the part named file and the "
            + "format (a name from the format registry, e.g. pdf) in format; modifier is optional. The part is streamed into the store. Needs write on the object. "
            + "409 when that format and modifier exist already (delete it first), also for the primary's own format.",
            responses = {@ApiResponse(responseCode = "201"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403"),
                    @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "409")})
    public ResponseEntity<RenditionDto> attach(@PathVariable long id, HttpServletRequest request) throws IOException, jakarta.servlet.ServletException {
        DMSSession session = DmsSessionFilter.session(request);
        Part part = request.getPart("file");
        String format = text(request, "format");
        if (part == null) {
            throw new BadRequestException("a part named file is required");
        }
        if (format == null || !FORMAT.matcher(format).matches()) {
            throw new BadRequestException("format is required");
        }
        String modifier = text(request, "modifier");
        if (modifier != null && !MODIFIER.matcher(modifier).matches()) {
            throw new BadRequestException("not a modifier");
        }
        String name = ContentsController.fileName(part);
        RenditionService.RenditionInfo info;
        try (InputStream in = part.getInputStream()) {
            info = RenditionService.attachRendition(session, id, format, modifier, name, part.getContentType(), in);
        } catch (RenditionService.ForbiddenToWriteException e) {
            throw new ForbiddenException();
        } catch (AccessDeniedException e) {
            throw new NotFoundException();
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("That format or modifier is not known");
        } catch (IOException e) {
            throw new UnavailableException("The content store could not take the file");
        }
        return ResponseEntity.created(location(id, info.format(), info.modifier())).body(dto(session, info));
    }

    @DeleteMapping("/{format}")
    @Operation(operationId = "deleteContentRendition", summary = "Delete an attached or generated rendition", description = "Never the primary: that is 400 primary_rendition. "
            + "Needs write on the object; 404 when there is no such rendition.",
            responses = {@ApiResponse(responseCode = "204"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403"), @ApiResponse(responseCode = "404")})
    public ResponseEntity<Void> delete(@PathVariable long id, @PathVariable String format,
                                       @Parameter(description = "e.g. thumb_256 or page_3") @RequestParam(required = false) String modifier,
                                       HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (!FORMAT.matcher(format).matches() || (modifier != null && !MODIFIER.matcher(modifier).matches())) {
            throw new NotFoundException();
        }
        try {
            RenditionService.deleteRendition(session, id, format, modifier);
        } catch (RenditionService.ForbiddenToWriteException e) {
            throw new ForbiddenException();
        } catch (AccessDeniedException e) {
            throw new NotFoundException();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{formatAndAction:.+}")
    @Operation(operationId = "transformContentRendition", summary = "Ask for a transformation: POST .../renditions/{format}:transform",
            description = "Queues the conversion of the file to {format} and answers 202 with Location (where to ask for the result) and Retry-After; 200 when it is ready "
                    + "already; 422 when it cannot be made. The result shows in the list. Asking again while it is pending queues nothing more. Needs read on the file. "
                    + "GET .../renditions/{format} does the same and streams the bytes when ready.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "202"), @ApiResponse(responseCode = "400"),
                    @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "422")})
    public ResponseEntity<?> transform(@PathVariable long id, @PathVariable String formatAndAction,
                                       @Parameter(description = "e.g. thumb_256 or page_3") @RequestParam(required = false) String modifier,
                                       HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (!formatAndAction.toLowerCase(Locale.ROOT).endsWith(TransformSuffix)) {
            throw new NotFoundException();
        }
        String format = formatAndAction.substring(0, formatAndAction.length() - TransformSuffix.length());
        if (!FORMAT.matcher(format).matches()) {
            throw new NotFoundException();
        }
        if (modifier != null && !MODIFIER.matcher(modifier).matches()) {
            throw new BadRequestException("not a modifier");
        }
        RenditionService.Result r;
        try {
            r = RenditionService.transform(session, id, format, modifier);
        } catch (AccessDeniedException e) {
            throw new NotFoundException();
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("That rendition cannot be made");
        }
        URI where = location(id, format, modifier);
        switch (r.status()) {
            case READY -> {
                return ResponseEntity.ok().location(where).body(new RenditionStatusDto("ready", format, modifier));
            }
            case PENDING -> {
                return ResponseEntity.accepted().location(where).header(HttpHeaders.RETRY_AFTER, "2")
                        .body(new RenditionStatusDto("pending", format, modifier));
            }
            default -> {
                return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON)
                        .body(new ErrorDto("rendition_failed", "The rendition could not be made"));
            }
        }
    }

    private static String text(HttpServletRequest request, String name) throws IOException, jakarta.servlet.ServletException {
        String v = request.getParameter(name);
        if (v == null) {
            Part p = request.getPart(name);
            if (p != null && p.getSize() < 1024) {
                try (InputStream in = p.getInputStream()) {
                    v = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        }
        return v == null || v.isBlank() ? null : v.strip();
    }

    private static URI location(long id, String format, String modifier) {
        return org.springframework.web.util.UriComponentsBuilder.fromPath("/api/v1/contents/{id}/renditions/{format}")
                .queryParamIfPresent("modifier", java.util.Optional.ofNullable(modifier)).buildAndExpand(id, format).encode().toUri();
    }

    static RenditionDto dto(DMSSession session, RenditionService.RenditionInfo i) {
        Content c = i.contentId() == null ? null : (Content) session.getSingleObjectById(Content.class, i.contentId());
        return dto(i, c == null ? null : ContentsController.created(c));
    }

    static RenditionDto dto(RenditionService.RenditionInfo i, java.time.Instant created) {
        String reason = null;
        if ("failed".equals(i.status())) {
            reason = i.error() != null && i.error().startsWith("no conversion") ? "no_conversion" : "conversion_failed";
        }
        return new RenditionDto(i.contentId(), i.format(), i.mimeType(), i.modifier(), i.size(),
                created, i.primary(), i.origin(), i.status(), reason);
    }

    @GetMapping("/{format}")
    @Operation(operationId = "getContentRendition", summary = "A rendition of a file", description = "200 with the bytes when the rendition is ready. Otherwise 202 "
            + "(queued, ask again; Retry-After says when) or 422 when it cannot be made. 404 for an unknown or unreadable "
            + "file, and for a format that is unknown.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "202"),
                    @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "422")})
    public ResponseEntity<?> rendition(@PathVariable long id, @PathVariable String format,
                                       @Parameter(description = "e.g. thumb_256 or page_3") @RequestParam(required = false) String modifier,
                                       HttpServletRequest request, HttpServletResponse response) throws IOException {
        DMSSession session = DmsSessionFilter.session(request);
        try {
            RenditionService.Result r = RenditionService.requestRenditionOfContent(session, id, format, modifier);
            switch (r.status()) {
                case READY -> {
                    Content c = RenditionService.openRenditionOfContent(session, id, format, modifier);
                    if (c == null) {
                        return pending(format, modifier);
                    }
                    ContentsController.stream(session, c, request, response);
                    return null;   // the bytes are written
                }
                case PENDING -> {
                    return pending(format, modifier);
                }
                default -> {
                    // the error text of a converter can name paths: it stays on the rendition for operators
                    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON)
                            .body(new ErrorDto("rendition_failed", "The rendition could not be made"));
                }
            }
        } catch (AccessDeniedException e) {
            throw new NotFoundException();   // unknown and unreadable look the same, as for the download
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("That rendition cannot be made");
        }
    }

    private static ResponseEntity<RenditionStatusDto> pending(String format, String modifier) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).header(HttpHeaders.RETRY_AFTER, "2")
                .body(new RenditionStatusDto("pending", format, modifier));
    }
}
