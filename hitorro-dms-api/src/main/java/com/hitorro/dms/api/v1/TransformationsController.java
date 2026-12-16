package com.hitorro.dms.api.v1;

import com.hitorro.basedms.exceptions.AccessDeniedException;
import com.hitorro.basedms.rendition.TransformationService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.TransformationDto;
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

/**
 * What the server can make of a format or of a file: the formats reachable through the conversion edges whose converter is
 * installed now (the format registry and the converter policy, nothing hard-coded).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "contents")
public class TransformationsController {
    @GetMapping("/formats/{format}/transformations")
    @Operation(operationId = "listFormatTransformations", summary = "The formats the server can make from this format",
            description = "Chains count (docx to pdf to png). 404 for a format that is not in the registry.")
    public List<TransformationDto> byFormat(@PathVariable String format, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (!format.matches("[A-Za-z0-9_.\\-]{1,64}")) {
            throw new NotFoundException();
        }
        List<TransformationService.Transformation> l = TransformationService.forFormat(session, format);
        if (l == null) {
            throw new NotFoundException();
        }
        return dtos(l);
    }

    @GetMapping("/contents/{id}/transformations")
    @Operation(operationId = "listContentTransformations", summary = "The formats the server can make from this file",
            description = "The same as the list for the file's format. Needs read on the file; 404 when it is unknown or unreadable.")
    public List<TransformationDto> byContent(@PathVariable long id, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        try {
            return dtos(TransformationService.forContent(session, id));
        } catch (AccessDeniedException | IllegalArgumentException e) {
            throw new NotFoundException();
        }
    }

    private static List<TransformationDto> dtos(List<TransformationService.Transformation> l) {
        List<TransformationDto> out = new ArrayList<>();
        for (TransformationService.Transformation t : l) {
            out.add(new TransformationDto(t.targetFormat(), t.mimeType(), t.viaChain(), t.modifiers()));
        }
        return out;
    }
}
