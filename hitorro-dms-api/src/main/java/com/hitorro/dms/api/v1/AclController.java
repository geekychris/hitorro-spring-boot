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

import com.hitorro.base.objects.Acl;
import com.hitorro.base.objects.AclEntry;
import com.hitorro.base.objects.AclLevel;
import com.hitorro.base.objects.ExtendedPermit;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.security.AclService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.Dtos.AclDto;
import com.hitorro.dms.api.v1.Dtos.CreateAclRequest;
import com.hitorro.dms.api.v1.Dtos.AclEntryDto;
import com.hitorro.dms.api.v1.Dtos.ObjectDto;
import com.hitorro.dms.api.v1.Dtos.SetAclRequest;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** ACL templates, and putting an ACL on an object. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "acls")
public class AclController {

    @GetMapping("/acls")
    @Operation(operationId = "listAcls", summary = "List the ACL templates")
    public List<AclDto> templates(HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        List<AclDto> out = new ArrayList<>();
        for (Acl a : AclService.templates(session)) {
            out.add(toDto(a));
        }
        return out;
    }

    @PostMapping("/acls")
    @Operation(operationId = "createAcl", summary = "Create an ACL", description = "Entries name accessor user, role, owner or world and a level; only administrators "
            + "create templates (403 otherwise). 409 when the name is taken.")
    public ResponseEntity<AclDto> create(@RequestBody CreateAclRequest body, HttpServletRequest request) {
        if (body == null || body.name() == null || body.name().isBlank()) {
            throw new BadRequestException("name is required");
        }
        DMSSession session = DmsSessionFilter.session(request);
        List<AclService.EntrySpec> specs = new ArrayList<>();
        try {
            for (AclEntryDto e : body.entries() == null ? List.<AclEntryDto>of() : body.entries()) {
                if (e == null || e.accessor() == null || e.level() == null) {
                    throw new BadRequestException("every entry needs an accessor and a level");
                }
                EnumSet<ExtendedPermit> permits = EnumSet.noneOf(ExtendedPermit.class);
                for (String p : e.permits() == null ? List.<String>of() : e.permits()) {
                    permits.add(ExtendedPermit.valueOf(p.toUpperCase(Locale.ROOT)));
                }
                specs.add(new AclService.EntrySpec(AclEntry.AccessorType.of(e.accessor()), e.name(),
                        AclLevel.valueOf(e.level().toUpperCase(Locale.ROOT)), permits));
            }
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("unknown accessor, level or permit");
        }
        if (AclService.find(session, body.name()) != null) {
            throw new ConflictException("an ACL called " + body.name() + " exists");
        }
        Acl acl;
        try {
            acl = AclService.create(session, body.name(), body.description(), Boolean.TRUE.equals(body.template()), specs);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.commit();
        return ResponseEntity.created(URI.create("/api/v1/acls/" + acl.getId())).body(toDto(acl));
    }

    @GetMapping("/objects/{guid}/acl")
    @Operation(operationId = "getObjectAcl", summary = "The ACL of an object", description = "404 when the object follows the realm rule and has none.")
    public AclDto get(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (o.getAcl() == null) {
            throw new NotFoundException();
        }
        return toDto(o.getAcl());
    }

    @PutMapping("/objects/{guid}/acl")
    @Operation(operationId = "setObjectAcl", summary = "Set the ACL of an object", description = "By name; needs the change-permission permit (403 otherwise).")
    public ObjectDto set(@PathVariable String guid, @RequestBody SetAclRequest body, HttpServletRequest request) {
        if (body == null || body.acl() == null || body.acl().isBlank()) {
            throw new BadRequestException("acl is required");
        }
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        Acl acl = AclService.find(session, body.acl());
        if (acl == null) {
            throw new BadRequestException("unknown ACL");
        }
        session.setAcl(o, acl);
        session.commit();
        return ObjectAccess.toDto(ObjectAccess.find(session, guid));
    }

    static AclDto toDto(Acl a) {
        List<AclEntryDto> entries = new ArrayList<>();
        for (AclEntry e : a.getEntries()) {
            entries.add(new AclEntryDto(e.getAccessorType().code(), AclEntry.NoName.equals(e.getAccessorName()) ? null : e.getAccessorName(),
                    e.getLevel().name(), e.getExtendedPermits().stream().map(Enum::name).sorted().toList()));
        }
        return new AclDto(a.getId(), a.getName(), a.getDescription(), a.getIsTemplate(), entries);
    }
}
