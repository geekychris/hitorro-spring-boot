package com.hitorro.dms.api.v1;

import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.search.SearchHit;
import com.hitorro.basedms.search.SearchIndexer;
import com.hitorro.basedms.search.SearchRequest;
import com.hitorro.basedms.search.SearchResult;
import com.hitorro.basedms.search.SearchService;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.DmsApiProperties;
import com.hitorro.dms.api.v1.ApiExceptions.BadRequestException;
import com.hitorro.dms.api.v1.ApiExceptions.ForbiddenException;
import com.hitorro.dms.api.v1.Dtos.ReindexResultDto;
import com.hitorro.dms.api.v1.Dtos.SearchHitDto;
import com.hitorro.dms.api.v1.Dtos.SearchResultDto;
import com.hitorro.dms.api.web.DmsSessionFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /api/v1/search}: full-text and attribute search. The index proposes candidates; each is then checked against
 * the database with the caller's session exactly as {@code listObjects} does, so a caller gets, and is told the count
 * of, only what they may browse.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "search")
public class SearchController {
    private final DmsApiProperties properties;

    public SearchController(DmsApiProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/search")
    @Operation(operationId = "searchObjects", summary = "Search objects",
            description = "Full-text search over the title, name, note and the extracted text of the newest version's content "
                    + "(txt, html, docx and pdf; the PDF rendition when the content itself has no text), with filters. Every word must occur; "
                    + "\"a phrase in quotes\" must occur as adjacent words. Filters combine with AND. Only objects the caller may browse are "
                    + "returned or counted, and words inside a file only find it for a caller who may read the file (browse alone finds the title, name and note). Each hit has a snippet (HTML escaped, matches in <mark>) and the folder path. "
                    + "Dates are ISO-8601 instants (2026-12-01T00:00:00Z) or plain dates (2026-12-01; a to date is inclusive of that day, UTC).",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400", description = "A bad page, size, sort, type or date"),
                    @ApiResponse(responseCode = "404", description = "folder is unknown or not visible to the caller")})
    public SearchResultDto search(
            @Parameter(description = "words to find; \"quotes\" for a phrase") @RequestParam(required = false) String q,
            @Parameter(description = "document, folder or container") @RequestParam(required = false) String type,
            @Parameter(description = "guid of a folder: only what is filed anywhere below it") @RequestParam(required = false) String folder,
            @Parameter(description = "owner's user name") @RequestParam(required = false) String owner,
            @Parameter(description = "creator's user name") @RequestParam(required = false) String creator,
            @Parameter(description = "created at or after", schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string")) @RequestParam(required = false) String createdFrom,
            @Parameter(description = "created at or before", schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string")) @RequestParam(required = false) String createdTo,
            @Parameter(description = "modified at or after", schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string")) @RequestParam(required = false) String modifiedFrom,
            @Parameter(description = "modified at or before", schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string")) @RequestParam(required = false) String modifiedTo,
            @Parameter(description = "a label on the version, e.g. APPROVED or CURRENT") @RequestParam(required = false) String label,
            @Parameter(description = "mime type of the content, e.g. application/pdf") @RequestParam(required = false) String mime,
            @Parameter(description = "format of the content, e.g. pdf or docx") @RequestParam(required = false) String format,
            @Parameter(description = "user who has it checked out") @RequestParam(required = false) String checkedOutBy,
            @Parameter(description = "relevance (default), modified (newest first) or title") @RequestParam(required = false) String sort,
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
        SearchRequest.Sort order;
        try {
            order = SearchRequest.Sort.parse(sort);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(e.getMessage());
        }
        String typeName = blankToNull(type);
        if (typeName != null) {
            typeName = typeName.toLowerCase(Locale.ROOT);
            if (!List.of("document", "folder", "container").contains(typeName)) {
                throw new BadRequestException("type must be document, folder or container");
            }
        }
        DMSSession session = DmsSessionFilter.session(request);
        String folderGuid = null;
        if (blankToNull(folder) != null) {
            VersionableObject f = ObjectAccess.find(session, folder);   // the folder must itself be visible
            if (!(f instanceof Folder)) {
                throw new BadRequestException("folder is not a folder");
            }
            folderGuid = f.getGuid();
        }
        SearchRequest sr = new SearchRequest(blankToNull(q), typeName, folderGuid, blankToNull(owner), blankToNull(creator),
                instant("createdFrom", createdFrom, false), instant("createdTo", createdTo, true),
                instant("modifiedFrom", modifiedFrom, false), instant("modifiedTo", modifiedTo, true),
                blankToNull(label), blankToNull(mime), blankToNull(format), blankToNull(checkedOutBy), order, page, pageSize);
        SearchResult result = SearchService.search(session, sr);
        List<SearchHitDto> items = new ArrayList<>();
        for (SearchHit h : result.hits()) {
            items.add(new SearchHitDto(ObjectAccess.toDto(h.object()), h.snippet(), h.path(), h.score()));
        }
        return new SearchResultDto(items, page, pageSize, result.total(), result.truncated());
    }

    @PostMapping("/admin/search/reindex")
    @Operation(operationId = "reindexSearch", summary = "Rebuild the search index",
            description = "Reads every document, folder and container from the database and rebuilds the search index; searches keep answering "
                    + "from the old index until the new one is complete. Administrators only (403 otherwise). Run it once after enabling search "
                    + "or setting an index path, and to repair an index that missed changes.",
            responses = {@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "403", description = "not an administrator")})
    public ReindexResultDto reindex(HttpServletRequest request) {
        DMSSession session = DmsSessionFilter.session(request);
        if (!session.getPrincipal().isAdmin() || session.getPrincipal().isAnonymous()) {
            throw new ForbiddenException();
        }
        return new ReindexResultDto(SearchIndexer.reindexAll());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static Instant instant(String name, String value, boolean endOfDay) {
        String v = blankToNull(value);
        if (v == null) {
            return null;
        }
        try {
            return Instant.parse(v);
        } catch (DateTimeParseException notAnInstant) {
            try {
                LocalDate day = LocalDate.parse(v);
                return endOfDay ? day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).minusMillis(1)
                        : day.atStartOfDay().toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException notADate) {
                throw new BadRequestException(name + " must be an ISO-8601 date-time or date");
            }
        }
    }
}
