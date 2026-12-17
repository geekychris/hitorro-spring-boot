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

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

/**
 * Request and response bodies of API v1. Entities never leave the API.
 */
public final class Dtos {
    private Dtos() {
    }

    @Schema(description = "A DMS object (a document, folder or container) or one version of it")
    public record ObjectDto(
            @Schema(description = "Global id; use it in every other call") String guid,
            @Schema(description = "document, folder or container", example = "document") String type,
            @Schema(description = "Title (documents) or name (folders)") String title,
            String note,
            @Schema(description = "Version label, e.g. 1.0") String versionLabel,
            @Schema(description = "guid of the first version: the same for every version of an object") String canonicalGuid,
            @Schema(description = "guid of the version this one was made from") String parentGuid,
            @Schema(description = "true for the newest version of its line") boolean head,
            String realm,
            String creator,
            Instant created,
            Instant modified,
            @Schema(description = "who has the object checked out, or null") String lockOwner,
            @Schema(description = "owner of the object (a user name), or null") String owner,
            @Schema(description = "name of the object's ACL, or null for an object that still follows the realm rule") String aclName) {
    }

    @Schema(description = "A named access control list")
    public record AclDto(Long id, String name, String description, boolean template, List<AclEntryDto> entries) {
    }

    @Schema(description = "One entry of an ACL")
    public record AclEntryDto(
            @Schema(description = "user, role, owner or world") String accessor,
            @Schema(description = "user or role name; null for owner and world") String name,
            @Schema(description = "NONE, BROWSE, READ, RELATE, VERSION, WRITE or DELETE") String level,
            @Schema(description = "extended permits: CHANGE_PERMISSION, CHANGE_OWNER, CHANGE_LOCATION, EXECUTE_LIFECYCLE, DELETE_OBJECT") List<String> permits) {
    }

    @Schema(description = "Create an ACL (a template for everyone to put on objects: administrators only)")
    public record CreateAclRequest(String name, String description, Boolean template, List<AclEntryDto> entries) {
    }

    @Schema(description = "Put an ACL on an object, by name")
    public record SetAclRequest(String acl) {
    }

    @Schema(description = "A symbolic label on a version")
    public record LabelDto(String label, String guid) {
    }

    @Schema(description = "Name the version a label points at")
    public record AssignLabelRequest(String guid) {
    }

    @Schema(description = "Check out an object")
    public record CheckoutRequest(String machine) {
    }

    @Schema(description = "Check in: the new version kind is major, minor or same")
    public record CheckinRequest(String kind, Boolean keepLock) {
    }

    @Schema(description = "One audit event")
    public record AuditEventDto(Instant time, String principal, String action, String guid, String versionLabel, String details, String clientIp) {
    }

    @Schema(description = "One page of results")
    public record PageDto<T>(List<T> items, int page, int size, long total) {
    }

    @Schema(description = "One search hit: an object the caller may browse, and where the search matched it")
    public record SearchHitDto(
            @Schema(description = "The newest version of the object") ObjectDto object,
            @Schema(description = "About 200 characters around the match; HTML safe: all text is escaped and the only markup is <mark> around the matched words. "
                    + "Taken from the extracted text of the content (only when the caller may read it), else the title, name or note.", example = "the <mark>payment</mark> terms are net 30")
            String snippet,
            @Schema(description = "Folder path the object is filed in (a folder: its own path); null when it is not in a folder", example = "/Contracts/2026")
            String path,
            @Schema(description = "Relevance score; 0 unless sorted by relevance") double score) {
    }

    @Schema(description = "One page of search hits")
    public record SearchResultDto(
            List<SearchHitDto> items,
            @Schema(description = "0 based") int page,
            int size,
            @Schema(description = "How many objects the caller may browse match; hidden matches are not counted") long total,
            @Schema(description = "true when the index had more candidates than its cap, so total counts only the best ones") boolean truncated) {
    }

    @Schema(description = "Outcome of a search re-index")
    public record ReindexResultDto(@Schema(description = "How many objects were indexed") int indexed) {
    }

    @Schema(description = "Outcome of an orphan file sweep (HITORRO-106)")
    public record OrphanSweepResultDto(
            @Schema(description = "true when nothing was deleted (the default)") boolean dryRun,
            @Schema(description = "Files younger than this are never touched") long minAgeMinutes,
            @Schema(description = "Files scanned in all file stores") long scanned,
            @Schema(description = "Files no content row references and that are old enough") long orphanCount,
            @Schema(description = "Their total size in bytes") long orphanBytes,
            @Schema(description = "Unreferenced files skipped because they are younger than the minimum age") long skippedTooNew,
            @Schema(description = "Files deleted (0 for a dry run)") long deletedCount,
            @Schema(description = "Bytes deleted") long deletedBytes,
            @Schema(description = "Files that could not be deleted") long failedCount,
            List<OrphanStoreDto> stores,
            @Schema(description = "Up to 1000 orphan files as store:relative/path") List<String> sample) {
    }

    @Schema(description = "One file store of an orphan sweep")
    public record OrphanStoreDto(String store, long scanned, long orphanCount, long orphanBytes, long skippedTooNew,
                                 long deletedCount, long deletedBytes, long failedCount,
                                 @Schema(description = "A real run deleted nothing here: the database references none of the store's files (wrong or empty database?)") boolean refused) {
    }

    @Schema(description = "Create an object")
    public record CreateObjectRequest(
            @Schema(description = "document or folder", example = "document", requiredMode = Schema.RequiredMode.REQUIRED) String type,
            @Schema(description = "Title of a document, name of a folder", requiredMode = Schema.RequiredMode.REQUIRED) String title,
            String note,
            @Schema(description = "guid of a container to put the object in") String container) {
    }

    @Schema(description = "Change an object; fields left out are not changed")
    public record PatchObjectRequest(String title, String note) {
    }

    @Schema(description = "Make a new version")
    public record CreateVersionRequest(
            @Schema(description = "major, minor or branch", example = "minor", requiredMode = Schema.RequiredMode.REQUIRED) String kind) {
    }

    @Schema(description = "The metadata of one stored file")
    public record ContentDto(
            @Schema(description = "Use with GET /api/v1/contents/{id}") long id,
            String fileName,
            String mimeType,
            long size,
            Instant created,
            @Schema(description = "Download path") String href) {
    }

    @Schema(description = "An error")
    public record ErrorDto(String error, String message) {
    }

    @Schema(description = "A folder of the tree")
    public record FolderDto(
            String guid,
            String name,
            @Schema(description = "Materialised path, e.g. /Projects/Hitorro/Specs", example = "/Projects/Hitorro") String path,
            @Schema(description = "guid of the parent folder; null for a cabinet") String parentGuid,
            boolean cabinet) {
    }

    @Schema(description = "Create folders: either path (every missing segment is made) or parent and name")
    public record CreateFolderRequest(
            @Schema(description = "Full path; missing segments are created. A cabinet needs an administrator.", example = "/Projects/Hitorro/Specs") String path,
            @Schema(description = "guid of the parent folder (with name)") String parent,
            @Schema(description = "Name of the new folder (with parent); omit parent to make a cabinet (administrators)") String name) {
    }

    @Schema(description = "Move an object. from defaults to its primary folder.")
    public record MoveRequest(@Schema(description = "guid of the folder it leaves", requiredMode = Schema.RequiredMode.NOT_REQUIRED) String from,
                              @Schema(description = "guid of the folder it goes to", requiredMode = Schema.RequiredMode.REQUIRED) String to) {
    }

    @Schema(description = "Link or unlink an object")
    public record FolderRef(@Schema(description = "guid of the folder", requiredMode = Schema.RequiredMode.REQUIRED) String folder) {
    }

    @Schema(description = "Where an object is filed")
    public record LocationsDto(@Schema(description = "guid of the primary folder") String primary, List<String> links) {
    }

    @Schema(description = "The state of a rendition that is not ready")
    public record RenditionStatusDto(String status, String format, String modifier) {
    }

    // ---- HITORRO-92: renditions, transformations, structure

    @Schema(description = "One rendition of a file. The first entry of the list is the primary: the uploaded file.")
    public record RenditionDto(
            @Schema(description = "Use with GET /api/v1/contents/{id}") Long contentId,
            String format,
            String mimeType,
            @Schema(description = "e.g. thumb_256 or page_3; null when there is none") String modifier,
            long size,
            Instant created,
            @Schema(description = "true for the uploaded file; it cannot be deleted") boolean primary,
            @Schema(description = "uploaded (the primary or a file attached by a user) or transformed (made by a converter)") String origin,
            @Schema(description = "ready, pending or failed") String status,
            @Schema(description = "why a failed one failed: no_conversion or conversion_failed; never converter output") String reason) {
    }

    @Schema(description = "A format the server can make from another one with the converters installed now")
    public record TransformationDto(
            String targetFormat,
            String mimeType,
            @Schema(description = "true when more than one conversion step is needed") boolean viaChain,
            @Schema(description = "modifier patterns that may be asked with it, e.g. thumb_{size}") List<String> modifiers) {
    }

    @Schema(description = "An assembly of a virtual document, without its tree (GET /api/v1/assemblies/{guid} has that)")
    public record AssemblySummaryDto(String guid, String name, String rootGuid, String label, String createdBy, Instant createdAt, boolean frozen) {
    }

    @Schema(description = "Change a child of a virtual document: its place, its binding or both")
    public record UpdateChildRequest(
            @Schema(description = "first, last, after:<containmentId> or an order number") String position,
            @Schema(description = "current (bind late), label (needs bindingLabel) or version (needs boundVersionGuid). Left out: the binding stays, unless a label or a version is given") String bindingKind,
            @Schema(description = "a label of the child, e.g. APPROVED") String bindingLabel,
            @Schema(description = "guid of the version to fix the child to") String boundVersionGuid,
            @Schema(description = "the child's own structure resolves with this row's label") Boolean useNodeLabel,
            @Schema(description = "display name of the node") String nodeName) {
    }

    @Schema(description = "The new order of all the children of a version")
    public record ReorderChildrenRequest(
            @Schema(description = "every containment id of the parent, once, in the wanted order", requiredMode = Schema.RequiredMode.REQUIRED) List<Long> containmentIds) {
    }

    // ---- phase 4: virtual documents, assemblies, lifecycles

    @Schema(description = "Add a child to a virtual document (a version of the parent)")
    public record AddChildRequest(
            @Schema(description = "guid of any version of the child", requiredMode = Schema.RequiredMode.REQUIRED) String childGuid,
            @Schema(description = "first, last (the default), after:<containmentId> or an order number") String position,
            @Schema(description = "bind to a label of the child (late); at most one of bindingLabel and boundVersionGuid") String bindingLabel,
            @Schema(description = "bind to this version of the child (early)") String boundVersionGuid,
            @Schema(description = "the child's own structure resolves with this row's label") Boolean useNodeLabel,
            @Schema(description = "display name of the node") String nodeName) {
    }

    @Schema(description = "A node of a structure: resolved, unresolved or truncated. A node the caller cannot browse is a HiddenNodeDto instead.")
    public sealed interface NodeDto permits StructureNodeDto, HiddenNodeDto {
    }

    @Schema(description = "A node the caller may browse")
    public record StructureNodeDto(
            @Schema(description = "e.g. /1000/2000; empty for the root") String path,
            Long containmentId,
            int orderNo,
            @Schema(description = "resolved or unresolved") String state,
            @Schema(description = "guid of the resolved version; null when unresolved") String guid,
            @Schema(description = "guid of the child's tree") String canonicalGuid,
            String title,
            String versionLabel,
            String nodeName,
            @Schema(description = "why an unresolved node is unresolved") String reason,
            @Schema(description = "false at BROWSE only: the metadata may be shown, the content may not be read") boolean contentAvailable,
            @Schema(description = "true when the structure below was not walked because of the depth limit") boolean truncated,
            List<NodeDto> children,
            @Schema(description = "how the row picks the child's version: current (late; the assembly label else CURRENT), label or version; null for the root")
            String bindingKind,
            @Schema(description = "the label of a label binding") String bindingLabel,
            @Schema(description = "guid of the version a version binding is fixed to") String boundVersionGuid) implements NodeDto {
    }

    @Schema(description = "A node the caller may not browse: its place in the order and nothing else")
    public record HiddenNodeDto(String path, Long containmentId, int orderNo, String state) implements NodeDto {
    }

    @Schema(description = "A containment row as the editor of the parent sees it")
    public record ChildDto(Long containmentId, int orderNo, String childCanonicalGuid, String bindingLabel, String boundVersionGuid,
                           boolean useNodeLabel, String nodeName) {
    }

    @Schema(description = "Take a snapshot of a virtual document")
    public record CreateAssemblyRequest(
            @Schema(description = "guid of the version whose structure is frozen", requiredMode = Schema.RequiredMode.REQUIRED) String rootGuid,
            @Schema(description = "the label rows without a binding resolve with; CURRENT when omitted") String label,
            String name,
            @Schema(description = "folder to file the assembly in, e.g. /Releases") String folderPath) {
    }

    @Schema(description = "An assembly and its frozen tree, as the caller may see it")
    public record AssemblyDto(String guid, String name, String rootGuid, String label, String createdBy, Instant createdAt,
                              boolean frozen, NodeDto root) {
    }

    public sealed interface DiffNode permits DiffEntryDto, HiddenDiffEntryDto {
    }

    @Schema(description = "One node of a diff")
    public record DiffEntryDto(String nodeKey, String canonicalGuid, Long containmentIdA, Long containmentIdB, String pathA, String pathB,
                               String versionA, String versionB, String versionLabelA, String versionLabelB) implements DiffNode {
    }

    @Schema(description = "A diff node the caller may not browse")
    public record HiddenDiffEntryDto(String nodeKey, boolean hidden, Long containmentIdA, Long containmentIdB, String pathA, String pathB) implements DiffNode {
    }

    @Schema(description = "What differs between two assemblies; entries are DiffEntryDto, or HiddenDiffEntryDto for a node the caller cannot browse")
    public record DiffDto(List<DiffNode> added, List<DiffNode> removed, List<DiffNode> moved, List<DiffNode> changed) {
    }

    @Schema(description = "The state of an assembly's rendition")
    public record AssemblyRenditionStatusDto(@Schema(description = "ready, pending or failed") String status, Long contentId, String error) {
    }

    @Schema(description = "Move an object to another state of its lifecycle")
    public record LifecycleMoveRequest(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String toState) {
    }

    @Schema(description = "The lifecycle an object follows and its state")
    public record LifecycleDto(String guid, String lifecycle, String state, List<String> labels) {
    }
}
