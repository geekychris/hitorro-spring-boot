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
import com.hitorro.basedms.containment.StructureResolver;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.Dtos.NodeDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The resolved structure of a virtual document. */
@RestController
@RequestMapping("/api/v1/objects/{guid}/structure")
@Tag(name = "structure")
public class StructureController {

    @GetMapping
    @Operation(operationId = "getStructure", summary = "The structure below a version, resolved",
            description = "label: the label rows without a binding resolve with (CURRENT when omitted). depth: 1 to 20, default 10. "
                    + "A node the caller cannot browse is a hidden node (its place only); BROWSE gives metadata without content.")
    public NodeDto structure(@PathVariable String guid, @RequestParam(required = false) String label,
                             @RequestParam(defaultValue = "10") int depth, HttpServletRequest request) {
        if (depth < 1 || depth > StructureResolver.MaxDepth) {
            throw new BadRequestException("depth is 1 to " + StructureResolver.MaxDepth);
        }
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject root = ObjectAccess.find(session, guid);
        try {
            return StructureDtos.node(StructureResolver.resolve(session, root, label == null || label.isBlank() ? null : label, depth));
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
    }
}
