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
import com.hitorro.basedms.lifecycle.LifecycleService;
import com.hitorro.basedms.security.LabelService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.Dtos.LifecycleDto;
import com.hitorro.dms.api.v1.Dtos.LifecycleMoveRequest;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Promote and demote an object along its lifecycle. Needs the execute-lifecycle permit. */
@RestController
@RequestMapping("/api/v1/objects/{guid}/lifecycle")
@Tag(name = "lifecycle")
public class LifecycleController {

    @PostMapping("/promote")
    @Operation(operationId = "promoteObject", summary = "Promote to a later state", description = "Checks the entry criteria of the state (409 with the reason when they are not met), sets its label and ACL.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403"), @ApiResponse(responseCode = "409")})
    public LifecycleDto promote(@PathVariable String guid, @RequestBody LifecycleMoveRequest body, HttpServletRequest request) {
        return move(guid, body, request, true);
    }

    @PostMapping("/demote")
    @Operation(operationId = "demoteObject", summary = "Demote to an earlier state", description = "Takes back the label of the state that is left.")
    public LifecycleDto demote(@PathVariable String guid, @RequestBody LifecycleMoveRequest body, HttpServletRequest request) {
        return move(guid, body, request, false);
    }

    private static LifecycleDto move(String guid, LifecycleMoveRequest body, HttpServletRequest request, boolean promote) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (body == null || body.toState() == null || body.toState().isBlank()) {
            throw new BadRequestException("toState is required");
        }
        try {
            if (promote) {
                LifecycleService.promote(session, o, body.toState());
            } else {
                LifecycleService.demote(session, o, body.toState());
            }
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        } catch (IllegalStateException e) {
            throw new ConflictException(e.getMessage());
        }
        session.commit();
        return new LifecycleDto(o.getGuid(), o.getLifecycle() == null ? null : o.getLifecycle().getName(),
                o.getLifecycleState() == null ? null : o.getLifecycleState().getName(), LabelService.labelsOf(session, o));
    }
}
