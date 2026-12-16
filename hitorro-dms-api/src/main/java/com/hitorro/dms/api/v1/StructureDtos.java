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

import com.hitorro.base.objects.Document;
import com.hitorro.base.objects.Folder;
import com.hitorro.base.objects.VersionableObject;
import com.hitorro.basedms.assembly.DiffResult;
import com.hitorro.basedms.containment.Node;
import com.hitorro.dms.api.v1.Dtos.DiffEntryDto;
import com.hitorro.dms.api.v1.Dtos.DiffNode;
import com.hitorro.dms.api.v1.Dtos.HiddenDiffEntryDto;
import com.hitorro.dms.api.v1.Dtos.HiddenNodeDto;
import com.hitorro.dms.api.v1.Dtos.NodeDto;
import com.hitorro.dms.api.v1.Dtos.StructureNodeDto;
import org.hibernate.Hibernate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Structure nodes and diffs as DTOs. A hidden node becomes a type that has no field that could hold a title or a guid. */
final class StructureDtos {
    private StructureDtos() {
    }

    static NodeDto node(Node n) {
        if (n.state() == Node.State.HIDDEN) {
            return new HiddenNodeDto(n.path(), n.containmentId(), n.orderNo(), "hidden");
        }
        VersionableObject v = n.version() == null ? null : (VersionableObject) Hibernate.unproxy(n.version());
        List<NodeDto> children = new ArrayList<>();
        for (Node c : n.children()) {
            children.add(node(c));
        }
        return new StructureNodeDto(n.path(), n.containmentId(), n.orderNo(), n.state().name().toLowerCase(Locale.ROOT),
                v == null ? null : v.getGuid(), n.childCanonicalGuid(), v == null ? null : title(v),
                v == null ? null : v.getVersionLabel(), n.nodeName(), n.reason(), n.contentAvailable(), n.truncated(), children,
                bindingKind(n.binding()), n.binding() == null ? null : n.binding().label(),
                n.binding() == null || n.binding().version() == null ? null : n.binding().version().getGuid());
    }

    /** current (late binding), label or version. */
    static String bindingKind(com.hitorro.basedms.containment.Binding b) {
        if (b == null) {
            return null;
        }
        return switch (b.kind()) {
            case LATE -> "current";
            case LABEL -> "label";
            case VERSION -> "version";
        };
    }

    static String title(VersionableObject v) {
        return v instanceof Document d ? d.getTitle() : v instanceof Folder f ? f.getName() : null;
    }

    static Dtos.DiffDto diff(DiffResult d) {
        return new Dtos.DiffDto(entries(d.added()), entries(d.removed()), entries(d.moved()), entries(d.changed()));
    }

    private static List<DiffNode> entries(List<DiffResult.Entry> l) {
        List<DiffNode> out = new ArrayList<>();
        for (DiffResult.Entry e : l) {
            out.add(e.hidden()
                    ? new HiddenDiffEntryDto(e.nodeKey(), true, e.containmentIdA(), e.containmentIdB(), e.pathA(), e.pathB())
                    : new DiffEntryDto(e.nodeKey(), e.canonicalGuid(), e.containmentIdA(), e.containmentIdB(), e.pathA(), e.pathB(),
                    e.versionA(), e.versionB(), e.versionLabelA(), e.versionLabelB()));
        }
        return out;
    }
}
