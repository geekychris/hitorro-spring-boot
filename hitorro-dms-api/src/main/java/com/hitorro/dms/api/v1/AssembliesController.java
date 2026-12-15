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

import com.hitorro.base.objects.Assembly;
import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.assembly.AssemblyRenderService;
import com.hitorro.basedms.assembly.AssemblyService;
import com.hitorro.basedms.folder.FolderService;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.AssemblyDto;
import com.hitorro.dms.api.v1.Dtos.CreateAssemblyRequest;
import com.hitorro.dms.api.v1.Dtos.DiffDto;
import com.hitorro.dms.api.v1.Dtos.AssemblyRenditionStatusDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/** Assemblies: frozen snapshots of a virtual document, their diff and their PDF. */
@RestController
@RequestMapping("/api/v1/assemblies")
@Tag(name = "assemblies")
public class AssembliesController {

    @PostMapping
    @Operation(operationId = "createAssembly", summary = "Take a snapshot", description = "Needs READ on the root and BROWSE on every node (403 with a count otherwise). 409 when a node cannot be resolved.",
            responses = {@ApiResponse(responseCode = "201"), @ApiResponse(responseCode = "403"), @ApiResponse(responseCode = "409")})
    public ResponseEntity<AssemblyDto> create(@RequestBody CreateAssemblyRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (body == null || body.rootGuid() == null) {
            throw new BadRequestException("rootGuid is required");
        }
        VersionableObject root = ObjectAccess.find(session, body.rootGuid());
        Folder folder = null;
        if (body.folderPath() != null && !body.folderPath().isBlank()) {
            folder = FolderService.resolvePath(session, body.folderPath());
            if (folder == null) {
                throw new BadRequestException("no such folder");
            }
        }
        Assembly a;
        try {
            a = AssemblyService.snapshot(session, root, blank(body.label()), body.name(), folder);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        } catch (IllegalStateException e) {
            throw new ConflictException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.status(HttpStatus.CREATED).body(dto(session, a));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getAssembly", summary = "An assembly and its tree", description = "{id} is the guid of the assembly. Every node is judged by the caller's access now.")
    public AssemblyDto get(@PathVariable String id, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        return dto(session, find(session, id));
    }

    @GetMapping("/{a}/diff/{b}")
    @Operation(operationId = "diffAssemblies", summary = "What changed from assembly a to assembly b", description = "Added, removed, moved and changed nodes, keyed by node key and the child's tree.")
    public DiffDto diff(@PathVariable String a, @PathVariable String b, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        return StructureDtos.diff(AssemblyService.diff(session, find(session, a), find(session, b)));
    }

    @PostMapping("/{id}/render")
    @Operation(operationId = "renderAssembly", summary = "Render the assembly to one PDF with a bookmark per node", description = "Only format=pdf. 202 while it is being made; asking again returns the finished one. Needs READ on every node (403 with a count otherwise).",
            responses = {@ApiResponse(responseCode = "200", description = "Ready"), @ApiResponse(responseCode = "202", description = "Queued or running"),
                    @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403")})
    public ResponseEntity<AssemblyRenditionStatusDto> render(@PathVariable String id, @RequestParam(defaultValue = "pdf") String format,
                                                     HttpServletRequest request) {
        if (!"pdf".equals(format.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("only format=pdf is supported");
        }
        DMSSession session = DmsSessionFilter.session(request);
        Assembly a = find(session, id);
        RenditionService.Result r;
        try {
            r = AssemblyRenderService.requestRender(session, a, "pdf", true);
        } catch (IllegalStateException e) {
            throw new ConflictException(e.getMessage());
        }
        session.commit();
        AssemblyRenditionStatusDto body = new AssemblyRenditionStatusDto(r.status().name().toLowerCase(Locale.ROOT), r.contentId(), r.error());
        return ResponseEntity.status(r.status() == RenditionService.Status.READY ? HttpStatus.OK : HttpStatus.ACCEPTED).body(body);
    }

    private static Assembly find(DMSSession session, String id) {
        Assembly a = null;
        if (id != null && id.matches("[A-Za-z0-9_.:\\-]{1,200}")) {
            try {
                a = AssemblyService.find(session, id);
            } catch (RuntimeException e) {
                a = null; // an unknown type code in the guid
            }
        }
        if (a == null) {
            throw new NotFoundException();
        }
        return a;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static AssemblyDto dto(DMSSession session, Assembly a) {
        AssemblyService.View v = AssemblyService.get(session, a);
        return new AssemblyDto(a.getGuid(), a.getName(), a.getRootVersion() == null ? null : a.getRootVersion().getGuid(), a.getLabelUsed(),
                a.getCreatedBy(), a.getCreatedAt() == null ? null : a.getCreatedAt().toInstant(), a.isFrozen(), StructureDtos.node(v.root()));
    }
}
