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

import com.hitorro.base.objects.Containment;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.containment.Binding;
import com.hitorro.basedms.containment.ContainmentService;
import com.hitorro.basedms.containment.Node;
import com.hitorro.basedms.containment.Position;
import com.hitorro.basedms.containment.StructureResolver;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.AddChildRequest;
import com.hitorro.dms.api.v1.Dtos.ChildDto;
import com.hitorro.dms.api.v1.Dtos.NodeDto;
import com.hitorro.dms.api.v1.Dtos.ReorderChildrenRequest;
import com.hitorro.dms.api.v1.Dtos.UpdateChildRequest;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** The children of a virtual document (one version of the parent). Editing needs VERSION on the parent and RELATE on the child. */
@RestController
@RequestMapping("/api/v1/objects/{guid}/children")
@Tag(name = "structure")
public class ChildrenController {

    @GetMapping
    @Operation(operationId = "listChildren", summary = "The children of a version, in order", description = "Resolved one level down. A child the caller cannot browse is a hidden node: its place, nothing else.")
    public List<NodeDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject parent = ObjectAccess.find(session, guid);
        Node root = StructureResolver.resolve(session, parent, null, 1);
        List<NodeDto> out = new ArrayList<>();
        for (Node n : root.children()) {
            out.add(StructureDtos.node(n));
        }
        return out;
    }

    @PostMapping
    @Operation(operationId = "addChild", summary = "Add a child", responses = {@ApiResponse(responseCode = "201"),
            @ApiResponse(responseCode = "409", description = "The child's structure contains the parent"),
            @ApiResponse(responseCode = "403", description = "Needs VERSION on the parent and RELATE on the child")})
    public ResponseEntity<ChildDto> add(@PathVariable String guid, @RequestBody AddChildRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject parent = ObjectAccess.find(session, guid);
        if (body == null || body.childGuid() == null) {
            throw new BadRequestException("childGuid is required");
        }
        VersionableObject child = ObjectAccess.find(session, body.childGuid());
        if (body.bindingLabel() != null && body.boundVersionGuid() != null) {
            throw new BadRequestException("bind to a label or to a version, not both");
        }
        Binding binding = binding(session, body.bindingLabel(), body.boundVersionGuid());
        if (body.useNodeLabel() != null) {
            binding.useNodeLabel(body.useNodeLabel());
        }
        if (body.nodeName() != null) {
            binding.named(body.nodeName());
        }
        Containment c;
        try {
            c = ContainmentService.addChild(session, parent, child, position(body.position()), binding);
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.status(HttpStatus.CREATED).body(dto(c));
    }

    @PatchMapping("/{containmentId}")
    @Operation(operationId = "updateChild", summary = "Move a child or change its binding in place",
            description = "position: first, last, after:<containmentId> or an order number. bindingKind: current (late), label (with bindingLabel, e.g. APPROVED) or version "
                    + "(with boundVersionGuid). Either or both; the row keeps its id and node key. Needs VERSION on the parent (RELATE on a version it is fixed to); 409 when the binding makes a cycle.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403"),
                    @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "409")})
    public ChildDto update(@PathVariable String guid, @PathVariable long containmentId, @RequestBody UpdateChildRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject parent = ObjectAccess.find(session, guid);
        if (body == null) {
            throw new BadRequestException("a body is required");
        }
        Containment row = row(session, parent, containmentId);
        boolean rebind = body.bindingKind() != null || body.bindingLabel() != null || body.boundVersionGuid() != null;
        if (!rebind && body.position() == null && body.useNodeLabel() == null && body.nodeName() == null) {
            throw new BadRequestException("nothing to change: give a position or a binding");
        }
        try {
            if (rebind || body.useNodeLabel() != null || body.nodeName() != null) {
                Binding binding = kindBinding(session, row, body);
                if (body.useNodeLabel() != null) {
                    binding.useNodeLabel(body.useNodeLabel());
                }
                if (body.nodeName() != null) {
                    binding.named(body.nodeName());
                }
                ContainmentService.rebind(session, row, binding);
            }
            if (body.position() != null) {
                ContainmentService.reorder(session, row, position(body.position()));
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return dto(row(session, parent, containmentId));
    }

    @PutMapping("/order")
    @Operation(operationId = "reorderChildren", summary = "Set the order of all the children at once",
            description = "containmentIds has to be every row of the parent exactly once (400 otherwise). Answers the children, resolved one level down, in the new order. Needs VERSION on the parent.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403")})
    public List<NodeDto> reorder(@PathVariable String guid, @RequestBody ReorderChildrenRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject parent = ObjectAccess.find(session, guid);
        List<Containment> rows = ContainmentService.children(session, parent);
        if (body == null || body.containmentIds() == null) {
            throw new BadRequestException("containmentIds is required");
        }
        java.util.Map<Long, Containment> byId = new java.util.LinkedHashMap<>();
        for (Containment c : rows) {
            byId.put(c.getId(), c);
        }
        List<Long> wanted = body.containmentIds();
        if (wanted.size() != byId.size() || new java.util.HashSet<>(wanted).size() != wanted.size() || !byId.keySet().containsAll(wanted)) {
            throw new BadRequestException("containmentIds must list every child of the parent exactly once");
        }
        // move to the end, in the wanted order, from the first row that is out of place
        int first = 0;
        List<Long> current = new ArrayList<>(byId.keySet());
        while (first < wanted.size() && wanted.get(first).equals(current.get(first))) {
            first++;
        }
        try {
            for (int i = first; i < wanted.size(); i++) {
                ContainmentService.reorder(session, byId.get(wanted.get(i)), Position.last());
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return list(guid, request);
    }

    @DeleteMapping
    @Operation(operationId = "removeChild", summary = "Remove a child (the child itself stays)", responses = {@ApiResponse(responseCode = "204"), @ApiResponse(responseCode = "404")})
    public ResponseEntity<Void> remove(@PathVariable String guid, @RequestParam long containmentId, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject parent = ObjectAccess.find(session, guid);
        Containment row = null;
        for (Containment c : ContainmentService.children(session, parent)) {
            if (c.getId() != null && c.getId() == containmentId) {
                row = c;
            }
        }
        if (row == null) {
            throw new NotFoundException();
        }
        try {
            ContainmentService.removeChild(session, row);
        } catch (IllegalStateException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.noContent().build();
    }

    private static Binding binding(DMSSession session, String label, String versionGuid) {
        if (label != null && versionGuid != null) {
            throw new BadRequestException("bind to a label or to a version, not both");
        }
        if (versionGuid != null) {
            return Binding.version(ObjectAccess.find(session, versionGuid));
        }
        return label != null ? Binding.label(label) : Binding.late();
    }

    /** The binding a PATCH asks for; with no kind and no label or version the row keeps the one it has. */
    private static Binding kindBinding(DMSSession session, Containment row, UpdateChildRequest body) {
        String kind = body.bindingKind() == null ? null : body.bindingKind().toLowerCase(java.util.Locale.ROOT);
        if (kind == null) {
            kind = body.boundVersionGuid() != null ? "version" : body.bindingLabel() != null ? "label" : keep(row);
        }
        switch (kind) {
            case "current" -> {
                if (body.bindingLabel() != null || body.boundVersionGuid() != null) {
                    throw new BadRequestException("bindingKind current takes no label and no version");
                }
                return Binding.late();
            }
            case "label" -> {
                if (body.bindingLabel() == null && kindOf(row).equals("label") && body.boundVersionGuid() == null) {
                    return Binding.label(row.getBindingLabel());
                }
                if (body.bindingLabel() == null || body.boundVersionGuid() != null) {
                    throw new BadRequestException("bindingKind label needs bindingLabel only");
                }
                return Binding.label(body.bindingLabel());
            }
            case "version" -> {
                if (body.boundVersionGuid() == null && kindOf(row).equals("version") && body.bindingLabel() == null) {
                    return Binding.version(row.getBoundVersion());
                }
                if (body.boundVersionGuid() == null || body.bindingLabel() != null) {
                    throw new BadRequestException("bindingKind version needs boundVersionGuid only");
                }
                return Binding.version(ObjectAccess.find(session, body.boundVersionGuid()));
            }
            default -> throw new BadRequestException("bindingKind is current, label or version");
        }
    }

    private static String keep(Containment row) {
        return kindOf(row);
    }

    private static String kindOf(Containment row) {
        return row.getBoundVersion() != null ? "version" : row.getBindingLabel() != null ? "label" : "current";
    }

    private static Containment row(DMSSession session, VersionableObject parent, long containmentId) {
        for (Containment c : ContainmentService.children(session, parent)) {
            if (c.getId() != null && c.getId() == containmentId) {
                return c;
            }
        }
        throw new NotFoundException();
    }

    private static Position position(String p) {
        if (p == null || p.isBlank() || p.equalsIgnoreCase("last")) {
            return Position.last();
        }
        if (p.equalsIgnoreCase("first")) {
            return Position.first();
        }
        try {
            if (p.toLowerCase(java.util.Locale.ROOT).startsWith("after:")) {
                return Position.after(Long.parseLong(p.substring("after:".length()).strip()));
            }
            return Position.at(Integer.parseInt(p.strip()));
        } catch (NumberFormatException e) {
            throw new BadRequestException("position is first, last, after:<containmentId> or an order number");
        }
    }

    private static ChildDto dto(Containment c) {
        return new ChildDto(c.getId(), c.getOrderNo(), c.getChildCanonicalGuid(), c.getBindingLabel(),
                c.getBoundVersion() == null ? null : c.getBoundVersion().getGuid(), c.isUseNodeLabel(), c.getNodeName());
    }
}
