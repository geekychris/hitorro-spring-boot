package com.hitorro.dms.api.v1;

import com.hitorro.base.objects.Assembly;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.assembly.AssemblyService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.Dtos.AssemblySummaryDto;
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

/** The assemblies taken of a virtual document. */
@RestController
@RequestMapping("/api/v1/objects/{guid}/assemblies")
@Tag(name = "assemblies")
public class ObjectAssembliesController {
    @GetMapping
    @Operation(operationId = "listObjectAssemblies", summary = "The assemblies of a virtual document, newest first",
            description = "The snapshots taken of any version of the document. One the caller may not browse is left out. Needs BROWSE on the document (404 otherwise).")
    public List<AssemblySummaryDto> list(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject root = ObjectAccess.find(session, guid);
        List<AssemblySummaryDto> out = new ArrayList<>();
        for (Assembly a : AssemblyService.listForRoot(session, root)) {
            out.add(new AssemblySummaryDto(a.getGuid(), a.getName(), a.getRootVersion() == null ? null : a.getRootVersion().getGuid(), a.getLabelUsed(),
                    a.getCreatedBy(), a.getCreatedAt() == null ? null : a.getCreatedAt().toInstant(), a.isFrozen()));
        }
        return out;
    }
}
