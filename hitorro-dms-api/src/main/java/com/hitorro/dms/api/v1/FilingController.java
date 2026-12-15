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

import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.folder.FolderService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.Dtos.FolderRef;
import com.hitorro.dms.api.v1.Dtos.LocationsDto;
import com.hitorro.dms.api.v1.Dtos.MoveRequest;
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

/**
 * Filing: move an object (primary folder), link it into another folder, unlink it. Needs CHANGE_LOCATION on the object
 * and RELATE on the target folder to move, RELATE on the folder to link or unlink; the object and the folders must be
 * visible to the caller (404 otherwise), a visible one that may not be used this way is 403.
 */
@RestController
@RequestMapping("/api/v1/objects/{guid}")
@Tag(name = "folders")
public class FilingController {
    private static final String Responses403 = "Visible, but the caller lacks CHANGE_LOCATION or RELATE";

    @PostMapping("/move")
    @Operation(operationId = "moveObject", summary = "Move an object", description = "from defaults to the primary folder. A moved primary folder keeps the other links. "
            + "A folder is moved with everything below it.", responses = {@ApiResponse(responseCode = "200"),
            @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403", description = Responses403),
            @ApiResponse(responseCode = "404"), @ApiResponse(responseCode = "409", description = "The name is taken at the target")})
    public LocationsDto move(@PathVariable String guid, @RequestBody MoveRequest body, HttpServletRequest request) {
        if (body == null || body.to() == null || body.to().isBlank()) {
            throw new BadRequestException("to is required");
        }
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        Folder to = FoldersController.folder(session, body.to());
        Folder from = null;
        if (body.from() != null && !body.from().isBlank()) {
            from = FoldersController.folder(session, body.from());
        } else if (o.getOwningContainer() instanceof Folder primary) {
            from = primary;
        }
        try {
            FolderService.move(session, o, from, to);
        } catch (FolderService.NameTakenException e) {
            throw new ConflictException(e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.saveOrUpdate(o);
        session.commit();
        return FoldersController.locations(o);
    }

    @PostMapping("/link")
    @Operation(operationId = "linkObject", summary = "Link an object into a folder (multi-filing)", responses = {@ApiResponse(responseCode = "200"),
            @ApiResponse(responseCode = "400"), @ApiResponse(responseCode = "403", description = Responses403), @ApiResponse(responseCode = "404")})
    public LocationsDto link(@PathVariable String guid, @RequestBody FolderRef body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        Folder folder = FoldersController.folder(session, folderGuid(body));
        try {
            FolderService.link(session, o, folder);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.saveOrUpdate(o);
        session.commit();
        return FoldersController.locations(o);
    }

    @PostMapping("/unlink")
    @Operation(operationId = "unlinkObject", summary = "Remove a link", description = "The primary folder cannot be unlinked (400): move the object instead.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400"),
                    @ApiResponse(responseCode = "403", description = Responses403), @ApiResponse(responseCode = "404")})
    public LocationsDto unlink(@PathVariable String guid, @RequestBody FolderRef body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        Folder folder = FoldersController.folder(session, folderGuid(body));
        try {
            FolderService.unlink(session, o, folder);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        session.saveOrUpdate(o);
        session.commit();
        return FoldersController.locations(o);
    }

    private static String folderGuid(FolderRef body) {
        if (body == null || body.folder() == null || body.folder().isBlank()) {
            throw new BadRequestException("folder is required");
        }
        return body.folder();
    }
}
