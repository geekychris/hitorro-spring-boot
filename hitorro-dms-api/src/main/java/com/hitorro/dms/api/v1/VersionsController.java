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

import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.SystemVersionException;
import com.hitorro.basedms.security.CheckoutService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.Dtos.CreateVersionRequest;
import com.hitorro.dms.api.v1.Dtos.ObjectDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /api/v1/objects/{guid}/versions}: the version tree of an object, and making a new version.
 */
@RestController
@RequestMapping("/api/v1/objects/{guid}/versions")
@Tag(name = "versions")
public class VersionsController {

    @GetMapping
    @Operation(operationId = "listObjectVersions", summary = "List the versions of an object", description = "Every version the caller can see, oldest first, including branches.")
    public List<ObjectDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject any = ObjectAccess.find(session, guid);
        VersionableObject root = any.getCanonical() != null ? any.getCanonical() : any;
        Map<String, VersionableObject> seen = new LinkedHashMap<>();
        collectTree(session, root, seen);
        List<ObjectDto> out = new ArrayList<>();
        for (VersionableObject v : seen.values()) {
            if (session.canRead(v)) {
                out.add(ObjectAccess.toDto(v));
            }
        }
        return out;
    }

    @PostMapping
    @Operation(operationId = "createObjectVersion", summary = "Make a new version", description = "major and minor extend the newest version (409 when the object is not at its head); "
            + "branch starts a side line from this version.")
    public ResponseEntity<ObjectDto> create(@PathVariable String guid, @RequestBody CreateVersionRequest body, HttpServletRequest request) {
        if (body == null || body.kind() == null) {
            throw new BadRequestException("kind is required: major, minor or branch");
        }
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (!session.canWrite(o)) {
            throw new ForbiddenException();
        }
        VersionableObject created;
        try {
            created = switch (body.kind().toLowerCase(java.util.Locale.ROOT)) {
                case "major" -> o.createMajorVersion();
                case "minor" -> o.createMinorVersion();
                case "branch" -> o.createBranchVersion(session, false);
                default -> throw new BadRequestException("kind must be major, minor or branch");
            };
        } catch (SystemVersionException e) {
            throw new ConflictException("Only the newest version can be extended; make a branch instead");
        }
        session.persist(created);
        session.commit();
        return ResponseEntity.created(URI.create("/api/v1/objects/" + created.getGuid())).body(ObjectAccess.toDto(created));
    }

    private static void collect(VersionableObject v, Map<String, VersionableObject> seen) {
        if (v == null || seen.putIfAbsent(v.getGuid(), v) != null) {
            return;
        }
        collect(v.getNextVersion(), seen);
        collect(v.getBranchVersion(), seen);
    }

    /** Every version of the tree, all branches included (the first branch pointer names only one). */
    private static void collectTree(DMSSession session, VersionableObject root, Map<String, VersionableObject> seen) {
        root.visitVersionTree(session, v -> {
            seen.putIfAbsent(v.getGuid(), v);
            return true;
        });
    }

    @PostMapping("/checkout")
    @Operation(operationId = "checkoutObject", summary = "Check out", description = "Locks the current version for the caller (423 when somebody else holds it).")
    public ObjectDto checkout(@PathVariable String guid, @RequestBody(required = false) Dtos.CheckoutRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        try {
            CheckoutService.checkout(session, o, body == null ? null : body.machine());
        } catch (IllegalStateException e) {
            throw new ConflictException(e.getMessage());
        }
        session.commit();
        return ObjectAccess.toDto(ObjectAccess.find(session, guid));
    }

    @PostMapping(value = "/checkin", consumes = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
    @Operation(operationId = "checkinObject", summary = "Check in (no new content)", description = "Makes one new version (major or minor) or keeps the same one, moves CURRENT and releases the lock.")
    public ResponseEntity<ObjectDto> checkin(@PathVariable String guid, @RequestBody Dtos.CheckinRequest body, HttpServletRequest request)
            throws SystemVersionException {
        if (body == null || body.kind() == null) {
            throw new BadRequestException("kind is required: major, minor or same");
        }
        return doCheckin(guid, body.kind(), Boolean.TRUE.equals(body.keepLock()), null, request);
    }

    @PostMapping(value = "/checkin", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "checkinObjectWithContent", summary = "Check in with new content", description = "multipart/form-data: the part kind (major, minor or same), "
            + "optionally keepLock (true/false) and the new file in the part named file. The file is stored on the version the "
            + "check-in makes (a file of the same name is replaced); exactly one version is created for major and minor.")
    public ResponseEntity<ObjectDto> checkinWithContent(@PathVariable String guid, HttpServletRequest request)
            throws SystemVersionException, java.io.IOException, jakarta.servlet.ServletException {
        String kind = request.getParameter("kind");
        if (kind == null || kind.isBlank()) {
            throw new BadRequestException("kind is required: major, minor or same");
        }
        boolean keepLock = Boolean.parseBoolean(request.getParameter("keepLock"));
        jakarta.servlet.http.Part part = request.getPart("file");
        return doCheckin(guid, kind, keepLock, part, request);
    }

    private ResponseEntity<ObjectDto> doCheckin(String guid, String kindName, boolean keepLock, jakarta.servlet.http.Part part,
                                                HttpServletRequest request) throws SystemVersionException {
        CheckoutService.Kind kind;
        try {
            kind = CheckoutService.Kind.valueOf(kindName.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("kind must be major, minor or same");
        }
        String name = part == null ? null : ContentsController.fileName(part);
        com.hitorro.base.objects.ContentType type = part == null ? null : ContentsController.contentType(part.getContentType(), name);
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        VersionableObject made;
        try {
            CheckoutService.ContentWriter writer = part == null ? null : target -> {
                try (java.io.InputStream in = part.getInputStream()) {
                    return target.setContent(name, type, in, (com.hitorro.base.objects.Store) null);
                }
            };
            made = CheckoutService.checkinWith(session, o, writer, kind, keepLock);
        } catch (IllegalStateException e) {
            session.rollback();
            throw new ConflictException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.ok(ObjectAccess.toDto(made));
    }

    @PostMapping("/cancel-checkout")
    @Operation(operationId = "cancelObjectCheckout", summary = "Cancel a check-out", description = "Releases the lock without making a version; only the lock owner can.")
    public ObjectDto cancelCheckout(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        CheckoutService.cancelCheckout(session, o);
        session.commit();
        return ObjectAccess.toDto(ObjectAccess.find(session, guid));
    }

    @PostMapping("/break-lock")
    @Operation(operationId = "breakObjectLock", summary = "Break a check-out (administrators)")
    public ObjectDto breakLock(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        CheckoutService.breakLock(session, o);
        session.commit();
        return ObjectAccess.toDto(ObjectAccess.find(session, guid));
    }
}
