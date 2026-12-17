package com.hitorro.dms.api.v1;

import com.hitorro.basedms.exceptions.AccessDeniedException;
import com.hitorro.basedms.rendition.RenditionService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.ApiExceptions.UnavailableException;
import com.hitorro.dms.api.v1.Dtos.RenditionDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;

/** HITORRO-98: replaces the bytes of a file's primary content in place (no new version). */
@RestController
@RequestMapping("/api/v1/contents/{id}/primary")
@Tag(name = "contents")
public class PrimaryContentController {
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(operationId = "replaceContentPrimary", summary = "Replace the primary rendition in place", description = "multipart/form-data with the file in the part named file. "
            + "The primary content of the current version gets the new bytes: same version, no new version is made, and the history of the old bytes is not kept. "
            + "The format is resolved again from the file; generated renditions are removed and made again, renditions that were attached stay. Needs write on the object; "
            + "409 when somebody else has the file checked out.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403"),
                    @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "409"), @ApiResponse(responseCode = "503")})
    public RenditionDto replace(@PathVariable long id, HttpServletRequest request) throws IOException, jakarta.servlet.ServletException {
        DMSSession session = DmsSessionFilter.session(request);
        Part part = request.getPart("file");
        if (part == null) {
            throw new BadRequestException("a part named file is required");
        }
        String name = ContentsController.fileName(part);
        RenditionService.RenditionInfo info;
        try (InputStream in = part.getInputStream()) {
            info = RenditionService.replacePrimary(session, id, name, part.getContentType(), in);
        } catch (RenditionService.ForbiddenToWriteException e) {
            throw new ForbiddenException();
        } catch (AccessDeniedException e) {
            throw new NotFoundException();
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("That is not the primary content of a file");
        } catch (IOException e) {
            throw new UnavailableException("The content store could not take the file");
        }
        return RenditionsController.dto(session, info);
    }
}
