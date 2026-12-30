/* Shared by the Next Stop page and the dashboard gadget. */
define('next-stop/common', ['wrm/context-path'], function (contextPath) {
    'use strict';

    var version = window.WRM.data.claim('com.garfieldarlene.jira.next-stop:next-stop-common.version');

    /* Builds an element. Text is always set as text, so Jira content is never treated as HTML. */
    function el(tag, attributes, children) {
        var node = document.createElement(tag);
        Object.keys(attributes || {}).forEach(function (name) {
            node.setAttribute(name, attributes[name]);
        });
        [].concat(children || []).forEach(function (child) {
            node.appendChild(typeof child === 'string' ? document.createTextNode(child) : child);
        });
        return node;
    }

    function clear(node) {
        while (node.firstChild) {
            node.removeChild(node.firstChild);
        }
    }

    /* Sends a GET, or a POST if there is a body, unless the method is given. */
    function request(path, body, method) {
        return fetch(contextPath() + '/rest/next-stop/1.0/' + path, {
            method: method || (body ? 'POST' : 'GET'),
            credentials: 'same-origin',
            headers: { 'Accept': 'application/json', 'Content-Type': 'application/json' },
            body: body ? JSON.stringify(body) : undefined
        }).then(function (response) {
            return response.json().catch(function () {
                return {};
            }).then(function (data) {
                if (!response.ok) {
                    var error = new Error(data.message || 'Jira answered with an error (' + response.status + ').');
                    error.status = response.status;
                    throw error;
                }
                return data;
            });
        });
    }

    function message(type, text) {
        return el('div', { 'class': 'aui-message aui-message-' + type }, el('p', {}, text));
    }

    function fill(select, placeholder, items, label) {
        clear(select);
        select.appendChild(el('option', { value: '' }, placeholder));
        items.forEach(function (item) {
            select.appendChild(el('option', { value: String(item.id) }, label(item)));
        });
    }

    function sprintLabel(sprint) {
        return sprint.name + (sprint.state === 'ACTIVE' ? ' (active)' : ' (future)');
    }

    /* A background image, so that the style sheet can choose the one for Jira's dark theme. */
    function logo() {
        return el('span', { 'class': 'next-stop-logo', role: 'img', 'aria-label': 'Next Stop' });
    }

    /* The logo, as a heading if wanted, with the version next to it. */
    function header(heading) {
        return el('div', { 'class': 'next-stop-header' }, [
            heading ? el('h2', {}, logo()) : logo(),
            el('span', { 'class': 'next-stop-version' }, 'v' + version)
        ]);
    }

    function issueLink(key) {
        return el('a', { href: contextPath() + '/browse/' + encodeURIComponent(key) }, key);
    }

    /* A time from the server in the browser's language and time zone. */
    function time(iso) {
        return new Date(iso).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
    }

    /* How a run went, in a few words. */
    function runResult(run) {
        var counts = run.moved + ' moved' + (run.notMoved ? ', ' + run.notMoved + ' not moved' : '');
        return {
            RUNNING: 'Running now', NOTHING_TO_MOVE: 'Nothing to move', NOT_RUN: 'Did not run', INTERRUPTED: 'Interrupted',
            FAILED: run.message ? 'Failed' : 'Failed: ' + counts
        }[run.status] || counts.charAt(0).toUpperCase() + counts.slice(1);
    }

    return {
        time: time, runResult: runResult, el: el, clear: clear, request: request, message: message, fill: fill,
        sprintLabel: sprintLabel, header: header, issueLink: issueLink
    };
});
