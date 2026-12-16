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

import com.hitorro.basedms.exceptions.AccessDeniedException;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.ErrorDto;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * One place that decides what a failure looks like. 404 is identical for unknown and invisible objects.
 */
@RestControllerAdvice(basePackageClasses = ApiExceptionHandler.class)
public class ApiExceptionHandler {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(NotFoundException.class)
    ResponseEntity<ErrorDto> notFound() {
        return reply(HttpStatus.NOT_FOUND, "not_found", "Not found");
    }

    /** Checked out by somebody else: 423 Locked, and who holds it. */
    @ExceptionHandler(com.hitorro.base.objects.ObjectLockedException.class)
    ResponseEntity<ErrorDto> locked(com.hitorro.base.objects.ObjectLockedException e) {
        return reply(HttpStatus.LOCKED, "locked", "Checked out by " + e.getLockOwner());
    }

    @ExceptionHandler({ForbiddenException.class, AccessDeniedException.class})
    ResponseEntity<ErrorDto> forbidden() {
        return reply(HttpStatus.FORBIDDEN, "forbidden", "Not permitted");
    }

    @ExceptionHandler(BadRequestException.class)
    ResponseEntity<ErrorDto> badRequest(BadRequestException e) {
        return reply(HttpStatus.BAD_REQUEST, "bad_request", e.getMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ErrorDto> unreadable() {
        return reply(HttpStatus.BAD_REQUEST, "bad_request", "The request could not be read");
    }

    @ExceptionHandler(ConflictException.class)
    ResponseEntity<ErrorDto> conflict(ConflictException e) {
        return reply(HttpStatus.CONFLICT, "conflict", e.getMessage());
    }

    /** A structure that would contain itself, a delete of something an assembly or a fixed binding needs, a refused promotion. */
    @ExceptionHandler({com.hitorro.basedms.containment.ContainmentCycleException.class,
            com.hitorro.basedms.assembly.VersionReferencedException.class,
            com.hitorro.basedms.lifecycle.LifecycleBlockedException.class})
    ResponseEntity<ErrorDto> blocked(RuntimeException e) {
        return reply(HttpStatus.CONFLICT, "conflict", e.getMessage());
    }

    /** A snapshot or a render needs access to every node: a count, never a name. */
    @ExceptionHandler(com.hitorro.basedms.assembly.AssemblyIncompleteException.class)
    ResponseEntity<ErrorDto> incomplete(com.hitorro.basedms.assembly.AssemblyIncompleteException e) {
        return reply(HttpStatus.FORBIDDEN, "forbidden", e.getMessage());
    }

    /** The primary rendition (the uploaded file) is never deleted. */
    @ExceptionHandler(com.hitorro.basedms.rendition.PrimaryRenditionException.class)
    ResponseEntity<ErrorDto> primaryRendition() {
        return reply(HttpStatus.BAD_REQUEST, "primary_rendition", "The primary rendition (the uploaded file) cannot be deleted");
    }

    @ExceptionHandler(com.hitorro.basedms.rendition.RenditionConflictException.class)
    ResponseEntity<ErrorDto> renditionExists(com.hitorro.basedms.rendition.RenditionConflictException e) {
        return reply(HttpStatus.CONFLICT, "conflict", e.getMessage());
    }

    @ExceptionHandler(com.hitorro.basedms.rendition.NoSuchRenditionException.class)
    ResponseEntity<ErrorDto> noSuchRendition() {
        return reply(HttpStatus.NOT_FOUND, "not_found", "Not found");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorDto> tooLarge() {
        return reply(HttpStatus.CONTENT_TOO_LARGE, "too_large", "The upload is too large");
    }

    @ExceptionHandler(ApiExceptions.UnavailableException.class)
    ResponseEntity<ErrorDto> unavailable(ApiExceptions.UnavailableException e) {
        return reply(HttpStatus.SERVICE_UNAVAILABLE, "unavailable", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorDto> other(Exception e) throws Exception {
        if (e instanceof org.springframework.web.ErrorResponse || e instanceof jakarta.servlet.ServletException) {
            throw e; // Spring's own handling (405, 415, ...)
        }
        LOG.error("unexpected failure in the DMS API", e);
        return reply(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "Something went wrong");
    }

    private static ResponseEntity<ErrorDto> reply(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(org.springframework.http.MediaType.APPLICATION_JSON).body(new ErrorDto(code, message));
    }
}
