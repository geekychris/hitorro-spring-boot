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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * Renditions on demand. The caller needs what reading the original content needs (the same check, so a rendition is
 * never more readable than its original). A rendition that is ready is streamed like any content (Range supported);
 * one that is not is queued once and answered 202 until it is ready.
 */
@RestController
@RequestMapping("/api/v1/contents/{id}/renditions")
@Tag(name = "contents")
public class RenditionsController {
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
