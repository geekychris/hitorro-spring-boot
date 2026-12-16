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

import com.hitorro.base.objects.Container;
import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.exceptions.AccessDeniedException;
import com.hitorro.basedms.folder.FolderService;
import com.hitorro.basedms.folder.Page;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.DmsApiProperties;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ConflictException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.CreateFolderRequest;
import com.hitorro.dms.api.v1.Dtos.FolderDto;
import com.hitorro.dms.api.v1.Dtos.FolderRef;
import com.hitorro.dms.api.v1.Dtos.LocationsDto;
import com.hitorro.dms.api.v1.Dtos.MoveRequest;
import com.hitorro.dms.api.v1.Dtos.ObjectDto;
import com.hitorro.dms.api.v1.Dtos.PageDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * The folder tree: look a folder up by path, list what is in it, create folders. All the rules (names, ACLs,
 * CHANGE_LOCATION, RELATE) are those of {@link FolderService}; this class only maps them to HTTP. A folder or object the
 * caller may not see is 404, one it can see but not use for the operation is 403, a name that is taken is 409.
 */
@RestController
@RequestMapping("/api/v1/folders")
@Tag(name = "folders")
public class FoldersController {
    private final DmsApiProperties properties;

    public FoldersController(DmsApiProperties properties) {
        this.properties = properties;
    }

    @GetMapping
    @Operation(operationId = "getFolderByPath", summary = "Find a folder by path", responses = {@ApiResponse(responseCode = "200"),
            @ApiResponse(responseCode = "400", description = "Not a valid path"),
            @ApiResponse(responseCode = "404", description = "No such folder, or not visible to the caller")})
    public FolderDto byPath(@Parameter(description = "e.g. /Projects/Hitorro/Specs; case-insensitive") @RequestParam String path,
                            HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        Folder f;
        try {
            f = FolderService.resolvePath(session, path);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        if (f == null || !session.canRead(f)) {
            throw new NotFoundException();
        }
        return toDto(f);
    }

    @GetMapping("/{guid}/children")
    @Operation(operationId = "listFolderChildren", summary = "List a folder", description = "Subfolders first (by name), then the other objects, newest first. "
            + "Only what the caller may browse is listed or counted.")
    public PageDto<ObjectDto> children(@PathVariable String guid,
                                       @Parameter(description = "0 based") @RequestParam(defaultValue = "0") int page,
                                       @Parameter(description = "at most the server's maximum page size") @RequestParam(required = false) Integer size,
                                       HttpServletRequest request) {
        if (page < 0) {
            throw new BadRequestException("page must be 0 or more");
        }
        int pageSize = size == null ? properties.getDefaultPageSize() : size;
        if (pageSize < 1) {
            throw new BadRequestException("size must be 1 or more");
        }
        pageSize = Math.min(pageSize, Math.min(properties.getMaxPageSize(), 1000));
        DMSSession session = DmsSessionFilter.session(request);
        Folder folder = folder(session, guid);
        Page<VersionableObject> result;
        try {
            result = FolderService.listChildren(session, folder, page, pageSize);
        } catch (AccessDeniedException e) {
            throw new NotFoundException();   // below BROWSE: as if it were not there
        }
        List<ObjectDto> items = new ArrayList<>();
        for (VersionableObject o : result.items()) {
            items.add(ObjectAccess.toDto(o));
        }
        return new PageDto<>(items, page, pageSize, result.total());
    }

    @PostMapping
    @Operation(operationId = "createFolder", summary = "Create a folder", description = "With path, every missing segment is created and the last folder is returned "
            + "(201 when something was created is not distinguished: the answer is always 201 with the folder). With parent and name, "
            + "one folder is created in the parent. A cabinet (no parent) needs an administrator.",
            responses = {@ApiResponse(responseCode = "201"), @ApiResponse(responseCode = "400"),
                    @ApiResponse(responseCode = "403"), @ApiResponse(responseCode = "404", description = "The parent is unknown or not visible"),
                    @ApiResponse(responseCode = "409", description = "A sibling of that name exists")})
    public ResponseEntity<FolderDto> create(@RequestBody CreateFolderRequest body, HttpServletRequest request) {
        if (body == null) {
            throw new BadRequestException("a body is required");
        }
        boolean byPath = body.path() != null && !body.path().isBlank();
        boolean byName = body.name() != null && !body.name().isBlank();
        if (byPath == byName) {
            throw new BadRequestException("give either path, or name (with an optional parent)");
        }
        DMSSession session = DmsSessionFilter.session(request);
        Folder created;
        try {
            if (byPath) {
                String path = body.path();
                if (body.parent() != null && !body.parent().isBlank()) {
                    if (path.startsWith("/")) {
                        throw new BadRequestException("with a parent, path must be relative to it");
                    }
                    Folder parent = folder(session, body.parent());
                    String base = parent.getPath();
                    path = (base.endsWith("/") ? base : base + "/") + path;
                }
                created = FolderService.mkdirs(session, path);
            } else {
                Folder parent = body.parent() == null || body.parent().isBlank() ? null : folder(session, body.parent());
                created = FolderService.createFolder(session, parent, body.name());
            }
        } catch (FolderService.NameTakenException e) {
            throw new ConflictException(e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        if (created == null) {
            throw new BadRequestException("the path has no folder name");
        }
        session.commit();
        return ResponseEntity.created(URI.create("/api/v1/objects/" + created.getGuid())).body(toDto(created));
    }

    /** The folder a guid names, 404 for anything else or when it is not visible. */
    static Folder folder(DMSSession session, String guid) {
        if (!(ObjectAccess.find(session, guid) instanceof Folder f)) {
            throw new NotFoundException();
        }
        return f;
    }

    static FolderDto toDto(Folder f) {
        Folder parent = f.getParentFolder();
        return new FolderDto(f.getGuid(), f.getName(), f.getPath(), parent == null ? null : parent.getGuid(), f.isCabinet());
    }

    static LocationsDto locations(VersionableObject o) {
        List<Container> all = FolderService.locations(o);
        String primary = o.getOwningContainer() == null ? null : o.getOwningContainer().getGuid();
        List<String> links = new ArrayList<>();
        for (Container c : all) {
            if (c.getGuid() != null && !c.getGuid().equals(primary)) {
                links.add(c.getGuid());
            }
        }
        return new LocationsDto(primary, links);
    }
}
