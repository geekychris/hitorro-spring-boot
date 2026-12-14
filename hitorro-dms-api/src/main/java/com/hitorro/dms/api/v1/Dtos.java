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
}
