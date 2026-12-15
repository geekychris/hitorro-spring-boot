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
import com.hitorro.base.objects.Document;
import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.DmsApiProperties;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.CreateObjectRequest;
import com.hitorro.dms.api.v1.Dtos.ObjectDto;
import com.hitorro.dms.api.v1.Dtos.PageDto;
import com.hitorro.dms.api.v1.Dtos.PatchObjectRequest;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.hibernate.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
 * {@code /api/v1/objects}: read, create, change, delete and list objects. Every lookup and list goes through the
 * session's SecurityService, so what the caller cannot see is not found and not listed.
 */
@RestController
@RequestMapping("/api/v1/objects")
@Tag(name = "objects")
public class ObjectsController {
    private static final String ListFrom = "from VersionableObject s";
    private static final String TypeRestriction = "type(s) in (Document, Folder, Container)";
    /** the escape character of the like patterns built from q */
    private static final char Esc = '!';

    private final DmsApiProperties properties;

    public ObjectsController(DmsApiProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/{guid}")
    @Operation(operationId = "getObject", summary = "Get an object", responses = {@ApiResponse(responseCode = "200"),
            @ApiResponse(responseCode = "404", description = "Unknown, or not visible to the caller")})
    public ObjectDto get(@PathVariable String guid, HttpServletRequest request) {
        return ObjectAccess.toDto(ObjectAccess.find(DmsSessionFilter.session(request), guid));
    }

    @GetMapping
    @Operation(operationId = "listObjects", summary = "List objects", description = "Newest versions only; ordered by creation. "
            + "q is a case-insensitive substring of the title, name or note.")
    public PageDto<ObjectDto> list(
            @Parameter(description = "document, folder or container") @RequestParam(required = false) String type,
            @Parameter(description = "guid of a container: only what is in it") @RequestParam(required = false) String container,
            @Parameter(description = "text to find") @RequestParam(required = false) String q,
            @Parameter(description = "0 based") @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "at most 200") @RequestParam(required = false) Integer size,
            HttpServletRequest request) {
        if (page < 0) {
            throw new BadRequestException("page must be 0 or more");
        }
        int pageSize = size == null ? properties.getDefaultPageSize() : size;
        if (pageSize < 1) {
            throw new BadRequestException("size must be 1 or more");
        }
        pageSize = Math.min(pageSize, properties.getMaxPageSize());
        DMSSession session = DmsSessionFilter.session(request);

        StringBuilder where = new StringBuilder(" where s.nextVersion is null");
        String root = rootFor(type);
        if (root == null) {
            where.append(" and ").append(TypeRestriction);
        }
        String from = root == null ? ListFrom : "from " + root + " s";
        String containerGuid = null;
        if (container != null && !container.isBlank()) {
            // the container must itself be visible
            containerGuid = ObjectAccess.find(session, container).getGuid();
            from += " join s.containers c";
            where.append(" and c.guid = :container");
        }
        String pattern = null;
        if (q != null && !q.isBlank()) {
            pattern = "%" + escapeLike(q.strip().toLowerCase(java.util.Locale.ROOT)) + "%";
            where.append(" and ").append(textPredicate(root));
        }

        String selectHql = "select s " + from + where + " order by s.id";
        String countHql = "select count(s) " + from + where;

        Query<VersionableObject> select = session.createQuery(session.filtered(selectHql, "s"), VersionableObject.class);
        Query<Long> count = session.createQuery(session.filtered(countHql, "s"), Long.class);
        for (Query<?> query : List.of(select, count)) {
            if (containerGuid != null) {
                query.setParameter("container", containerGuid);
            }
            if (pattern != null) {
                query.setParameter("q", pattern);
            }
            session.bindSecurity(query);
        }
        select.setFirstResult(Math.multiplyExact(page, pageSize));
        select.setMaxResults(pageSize);

        List<ObjectDto> items = new ArrayList<>();
        for (VersionableObject o : select.list()) {
            items.add(ObjectAccess.toDto(o));
        }
        Long total = count.uniqueResult();
        return new PageDto<>(items, page, pageSize, total == null ? 0 : total);
    }

    @PostMapping
    @Operation(operationId = "createObject", summary = "Create an object")
    public ResponseEntity<ObjectDto> create(@RequestBody CreateObjectRequest body, HttpServletRequest request) {
        if (body == null || body.type() == null || body.title() == null || body.title().isBlank()) {
            throw new BadRequestException("type and title are required");
        }
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject created;
        switch (body.type().toLowerCase(java.util.Locale.ROOT)) {
            case "document" -> {
                Document d = new Document();
                d.setTitle(body.title());
                created = d;
            }
            case "folder" -> {
                Folder f = new Folder();
                f.setName(body.title());
                f.setQueryString("from com.hitorro.base.objects.VersionableObject s join s.containers c where c.id = :id");
                created = f;
            }
            default -> throw new BadRequestException("type must be document or folder");
        }
        if (body.note() != null) {
            created.setNote(body.note());
        }
        Container parent = null;
        if (body.container() != null && !body.container().isBlank()) {
            VersionableObject c = ObjectAccess.find(session, body.container());
            if (!(c instanceof Container cc)) {
                throw new BadRequestException("container is not a container");
            }
            if (!session.canWrite(cc)) {
                throw new ForbiddenException();
            }
            parent = cc;
        }
        if (parent instanceof Folder pf && created instanceof Folder f) {
            // a folder in a folder is part of the tree: it gets its path, and a name that is taken is 409
            try {
                created = com.hitorro.basedms.folder.FolderService.createFolder(session, pf, f.getName());
            } catch (com.hitorro.basedms.folder.FolderService.NameTakenException e) {
                throw new ApiExceptions.ConflictException(e.getMessage());
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(e.getMessage());
            }
            if (body.note() != null) {
                created.setNote(body.note());
            }
        } else {
            session.persist(created);
            if (parent != null) {
                created.addContainer(parent);
                if (parent instanceof Folder pf) {
                    created.setOwningContainer(pf);   // the folder it is created in is its primary location
                }
            }
        }
        session.commit();
        return ResponseEntity.created(URI.create("/api/v1/objects/" + created.getGuid())).body(ObjectAccess.toDto(created));
    }

    @PatchMapping("/{guid}")
    @Operation(operationId = "patchObject", summary = "Change an object", description = "Fields that are left out are not changed.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "403", description = "Visible, but not writable"),
                    @ApiResponse(responseCode = "404")})
    public ObjectDto patch(@PathVariable String guid, @RequestBody PatchObjectRequest body, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (!session.canWrite(o)) {
            throw new ForbiddenException();
        }
        if (body == null) {
            throw new BadRequestException("a body is required");
        }
        if (body.title() != null) {
            if (body.title().isBlank()) {
                throw new BadRequestException("title must not be empty");
            }
            if (o instanceof Document d) {
                d.setTitle(body.title());
            } else if (o instanceof Folder f) {
                f.setName(body.title());
            } else {
                throw new BadRequestException("this object has no title");
            }
        }
        if (body.note() != null) {
            o.setNote(body.note());
        }
        session.saveOrUpdate(o);
        session.commit();
        return ObjectAccess.toDto(o);
    }

    @DeleteMapping("/{guid}")
    @Operation(operationId = "deleteObject", summary = "Delete an object", responses = {@ApiResponse(responseCode = "204"),
            @ApiResponse(responseCode = "403", description = "Visible, but not deletable"), @ApiResponse(responseCode = "404")})
    public ResponseEntity<Void> delete(@PathVariable String guid, HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        VersionableObject o = ObjectAccess.find(session, guid);
        if (!session.canDelete(o)) {
            throw new ForbiddenException();
        }
        session.delete(o);
        session.commit();
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }

    /** The entity to list from for a type, or null for all the types of the API. */
    private static String rootFor(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        return switch (type.toLowerCase(java.util.Locale.ROOT)) {
            case "document" -> "Document";
            case "folder" -> "Folder";
            case "container" -> "Container";
            default -> throw new BadRequestException("type must be document, folder or container");
        };
    }

    /** The condition for q, with the subqueries the entity needs; the pattern is the bound parameter :q */
    private static String textPredicate(String root) {
        String like = " like :q escape '" + Esc + "'";
        String note = "lower(s.note)" + like;
        if ("Document".equals(root)) {
            return "(lower(s.title)" + like + " or " + note + ")";
        }
        if ("Folder".equals(root)) {
            return "(lower(s.name)" + like + " or " + note + ")";
        }
        if ("Container".equals(root)) {
            return "(" + note + ")";
        }
        return "(" + note + " or s.id in (select d.id from Document d where lower(d.title)" + like + ")"
                + " or s.id in (select f.id from Folder f where lower(f.name)" + like + "))";
    }

    /** Make a user's text literal in a like pattern: the wildcards % and _ and the escape character itself. */
    public static String escapeLike(String text) {
        StringBuilder b = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c == '%' || c == '_' || c == Esc) {
                b.append(Esc);
            }
            b.append(c);
        }
        return b.toString();
    }

    @SuppressWarnings("unused")
    private static NotFoundException notFound() {
        return new NotFoundException();
    }
}
