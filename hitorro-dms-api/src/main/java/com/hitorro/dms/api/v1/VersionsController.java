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
    @Operation(summary = "List the versions of an object", description = "Every version the caller can see, oldest first, including branches.")
    public List<ObjectDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject any = ObjectAccess.find(session, guid);
        VersionableObject root = any.getCanonical() != null ? any.getCanonical() : any;
        Map<String, VersionableObject> seen = new LinkedHashMap<>();
        collect(root, seen);
        List<ObjectDto> out = new ArrayList<>();
        for (VersionableObject v : seen.values()) {
            if (session.canRead(v)) {
                out.add(ObjectAccess.toDto(v));
            }
        }
        return out;
    }

    @PostMapping
    @Operation(summary = "Make a new version", description = "major and minor extend the newest version (409 when the object is not at its head); "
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
                case "branch" -> o.createBranchVersion();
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
}
