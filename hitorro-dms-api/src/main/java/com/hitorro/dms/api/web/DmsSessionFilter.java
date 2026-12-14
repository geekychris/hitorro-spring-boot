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
package com.hitorro.dms.api.web;

import com.hitorro.basedms.session.DMSRealmSecurityModel;
import com.hitorro.basedms.session.DMSSession;
import com.hitorro.dms.api.security.DmsAuthentication;
import com.hitorro.dms.api.security.DmsSessions;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * One {@link DMSSession} per request, for the authenticated principal, with the realm security model on. It stays open
 * until the response is complete (controllers write streamed bodies on the request thread, before this filter
 * returns) and is then rolled back and closed: controllers commit what they write themselves.
 * <p/>
 * Sits behind authentication and authorization in the chain, so it only runs for requests that are allowed in.
 */
public class DmsSessionFilter extends OncePerRequestFilter {
    /** Request attribute holding the session. */
    public static final String SessionAttribute = DmsSessionFilter.class.getName() + ".SESSION";

    private final DmsSessions sessions;

    public DmsSessionFilter(DmsSessions sessions) {
        this.sessions = sessions;
    }

    /** The session of the current request. */
    public static DMSSession session(HttpServletRequest request) {
        Object s = request.getAttribute(SessionAttribute);
        if (s == null) {
            throw new IllegalStateException("no DMS session on this request");
        }
        return (DMSSession) s;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (!(a instanceof DmsAuthentication d) || !d.isMapped()) {
            chain.doFilter(request, response);
            return;
        }
        DMSSession session = sessions.open();
        try {
            session.setSecurityModel(DMSRealmSecurityModel.me);
            session.setPrincipal(d.dmsPrincipal());
            session.setClientIp(request.getRemoteAddr());
            request.setAttribute(SessionAttribute, session);
            chain.doFilter(request, response);
        } finally {
            request.removeAttribute(SessionAttribute);
            sessions.close(session);
        }
    }
}
