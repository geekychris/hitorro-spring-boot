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

import com.hitorro.base.objects.AuditEvent;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.Dtos.AuditEventDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/** The audit trail of an object. Needs the view_audit permission (or an administrator). */
@RestController
@RequestMapping("/api/v1/objects/{guid}/audit")
@Tag(name = "audit")
public class AuditController {

    @GetMapping
    @Operation(operationId = "listAudit", summary = "The audit trail of an object", description = "Oldest first. 403 without the view_audit permission.")
    public List<AuditEventDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        List<AuditEventDto> out = new ArrayList<>();
        for (AuditEvent e : session.listAudit(o)) {
            out.add(new AuditEventDto(e.getTime() == null ? null : e.getTime().toInstant(), e.getPrincipal(), e.getAction(),
                    e.getObjectGuid(), e.getVersionLabel(), e.getDetails(), e.getClientIp()));
        }
        return out;
    }
}
