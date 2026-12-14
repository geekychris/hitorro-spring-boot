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
import com.hitorro.dms.api.v1.ApiExceptions.NotFoundException;
import com.hitorro.dms.api.v1.Dtos.ObjectDto;
import com.hitorro.util.typesystem.HTSerializable;

import java.time.Instant;
import java.util.Date;
import java.util.regex.Pattern;

/**
 * Finding objects for the API and turning them into DTOs. Everything is fetched through the session, so the
 * SecurityService decides what is visible; an object the caller may not see is reported as not found.
 */
final class ObjectAccess {
    private static final Pattern GUID = Pattern.compile("[A-Za-z0-9_.:\\-]{1,200}");

    private ObjectAccess() {
    }

    /** The object a guid names, or {@link NotFoundException} (unknown, malformed, not an object, or not visible). */
    static VersionableObject find(DMSSession session, String guid) {
        if (guid == null || !GUID.matcher(guid).matches()) {
            throw new NotFoundException();
        }
        HTSerializable o;
        try {
            o = session.getObjectFromGuid(guid);
        } catch (RuntimeException e) {
            // an unknown type code in the guid
            throw new NotFoundException();
        }
        if (o == null) {
            throw new NotFoundException();
        }
        o = session.getNonProxyObject(o);
        if (!(o instanceof VersionableObject vo) || !isApiType(vo) || !session.canRead(vo)) {
            throw new NotFoundException();
        }
        return vo;
    }

    /** The types the API exposes; users, roles and the like are not objects of the API. */
    static boolean isApiType(VersionableObject o) {
        return o instanceof Document || o instanceof Folder || o instanceof Container;
    }

    static String typeName(VersionableObject o) {
        if (o instanceof Document) {
            return "document";
        }
        if (o instanceof Folder) {
            return "folder";
        }
        if (o instanceof Container) {
            return "container";
        }
        return o.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
    }

    static ObjectDto toDto(VersionableObject o) {
        String title = o instanceof Document d ? d.getTitle() : o instanceof Folder f ? f.getName() : null;
        VersionableObject parent = o.getParentVersion();
        return new ObjectDto(o.getGuid(), typeName(o), title, o.getNote(), o.getVersionLabel(), o.getCanonicalGuid(),
                parent == null ? null : parent.getGuid(), o.getNextVersion() == null, o.getRealm(), o.getCreator(),
                instant(o.getCreationDate()), instant(o.getModifiedDate()), o.getLockOwner(),
                o.getOwner() == null ? null : o.getOwner().getName(), o.getAcl() == null ? null : o.getAcl().getName());
    }

    private static Instant instant(Date d) {
        return d == null ? null : Instant.ofEpochMilli(d.getTime());
    }
}
