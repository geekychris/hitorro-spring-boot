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
import com.hitorro.basedms.security.LabelService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.AssignLabelRequest;
import com.hitorro.dms.api.v1.Dtos.LabelDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** Symbolic labels of a version tree. CURRENT and LATEST are read-only. */
@RestController
@RequestMapping("/api/v1/objects/{guid}/labels")
@Tag(name = "labels")
public class LabelsController {

    @GetMapping
    @Operation(operationId = "listLabels", summary = "The labels of the tree this object is in", description = "Includes CURRENT and LATEST, which cannot be changed.")
    public List<LabelDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        VersionableObject root = o.getCanonical() != null ? o.getCanonical() : o;
        List<LabelDto> out = new ArrayList<>();
        root.visitVersionTree(session, v -> {
            if (session.canRead(v)) {
                for (String name : LabelService.labelsOf(session, v)) {
                    out.add(new LabelDto(name, v.getGuid()));
                }
            }
            return true;
        });
        return out;
    }

    @PutMapping("/{label}")
    @Operation(operationId = "assignLabel", summary = "Put a label on a version", description = "The version is the guid in the path; an existing label of that name moves here. 403 below VERSION access; 400 for CURRENT and LATEST.")
    public ResponseEntity<LabelDto> assign(@PathVariable String guid, @PathVariable String label, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        try {
            LabelService.assignLabel(session, o, label);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.ok(new LabelDto(label, o.getGuid()));
    }

    @DeleteMapping("/{label}")
    @Operation(operationId = "removeLabel", summary = "Remove a label from this version")
    public ResponseEntity<Void> remove(@PathVariable String guid, @PathVariable String label, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        boolean removed;
        try {
            removed = LabelService.removeLabel(session, o, label);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        if (!removed) {
            throw new NotFoundException();
        }
        session.commit();
        return ResponseEntity.noContent().build();
    }
}
