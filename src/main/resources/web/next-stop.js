/* The Next Stop page: choose two sprints, preview the transfer, select issues, run it. */
AJS.toInit(function () {
    'use strict';

    var root = document.getElementById('next-stop');
    if (!root) {
        return;
    }
    var API = AJS.contextPath() + '/rest/next-stop/1.0/';
    var OUTCOMES = {
        READY: ['Will move', 'aui-lozenge-current'],
        MOVED: ['Moved', 'aui-lozenge-success'],
        NOT_SELECTED: ['Not selected', 'aui-lozenge-default'],
        SKIPPED: ['Will stay', 'aui-lozenge-moved'],
        FAILED: ['Failed', 'aui-lozenge-error']
    };
    var RESULTS = {
        COMPLETED: ['success', 'All selected issues were moved.'],
        PARTIALLY_COMPLETED: ['warning', 'Some selected issues were moved. The others stayed where they were.'],
        NOTHING_TO_MOVE: ['info', 'There are no incomplete issues in this sprint.'],
        FAILED: ['error', 'No issues were moved.']
    };
    // Changes with every new selection or request, so that late answers can be recognised.
    var generation = 0;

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

    function request(path, body) {
        return fetch(API + path, {
            method: body ? 'POST' : 'GET',
            credentials: 'same-origin',
            headers: { 'Accept': 'application/json', 'Content-Type': 'application/json' },
            body: body ? JSON.stringify(body) : undefined
        }).then(function (response) {
            return response.json().catch(function () {
                return {};
            }).then(function (data) {
                if (!response.ok) {
                    throw new Error(data.message || 'Jira answered with an error (' + response.status + ').');
                }
                return data;
            });
        });
    }

    function message(type, text) {
        return el('div', { 'class': 'aui-message aui-message-' + type }, el('p', {}, text));
    }

    function picker(name, title) {
        var board = el('select', { id: 'next-stop-' + name + '-board', 'class': 'select' });
        var sprint = el('select', { id: 'next-stop-' + name + '-sprint', 'class': 'select' });
        return {
            board: board,
            sprint: sprint,
            node: el('div', { 'class': 'next-stop-side', role: 'group', 'aria-labelledby': 'next-stop-' + name }, [
                el('h3', { id: 'next-stop-' + name }, title),
                el('label', { 'for': board.id }, 'Board'), board,
                el('label', { 'for': sprint.id }, 'Sprint'), sprint
            ])
        };
    }

    function fill(select, placeholder, items, label) {
        clear(select);
        select.appendChild(el('option', { value: '' }, placeholder));
        items.forEach(function (item) {
            select.appendChild(el('option', { value: String(item.id) }, label(item)));
        });
    }

    var source = picker('source', 'From');
    var destination = picker('destination', 'To');
    var previewButton = el('button', { type: 'submit', 'class': 'aui-button aui-button-primary' }, 'Preview');
    var form = el('form', { 'class': 'aui' }, [
        el('div', { 'class': 'next-stop-groups' }, [source.node, destination.node]),
        previewButton
    ]);
    var report = el('div', { 'class': 'next-stop-report', 'aria-live': 'polite' });
    root.appendChild(el('h2', {}, 'Next Stop'));
    root.appendChild(el('p', {}, 'Move the incomplete issues of an active sprint to another sprint.'));
    root.appendChild(form);
    root.appendChild(report);

    function selection() {
        return {
            sourceBoardId: Number(source.board.value),
            sourceSprintId: Number(source.sprint.value),
            destinationBoardId: Number(destination.board.value),
            destinationSprintId: Number(destination.sprint.value)
        };
    }

    /* A preview only holds for the selection it was made for. */
    function changed() {
        generation += 1;
        clear(report);
        previewButton.disabled = !(source.sprint.value && destination.sprint.value
            && source.sprint.value !== destination.sprint.value);
    }

    function showError(error) {
        clear(report);
        report.appendChild(message('error', error.message));
    }

    function loadSprints(side) {
        var boardId = side.board.value;
        fill(side.sprint, boardId ? 'Loading…' : 'Choose a board first', []);
        side.sprint.disabled = true;
        changed();
        if (!boardId) {
            return;
        }
        request('boards/' + boardId + '/sprints').then(function (sprints) {
            if (side.board.value !== boardId) {
                return;
            }
            var usable = side === source
                ? sprints.filter(function (s) { return s.state === 'ACTIVE'; })
                : sprints;
            var none = side === source ? 'No active sprint on this board' : 'No active or future sprint on this board';
            fill(side.sprint, usable.length ? 'Choose a sprint' : none, usable, function (s) {
                return s.name + (s.state === 'ACTIVE' ? ' (active)' : ' (future)');
            });
            side.sprint.disabled = !usable.length;
            if (side === source && usable.length === 1) {
                side.sprint.value = String(usable[0].id);
            }
            changed();
        }).catch(function (error) {
            if (side.board.value === boardId) {
                fill(side.sprint, 'Sprints could not be loaded', []);
                showError(error);
            }
        });
    }

    /* A checkbox per movable issue, all ticked at first, and one in the heading for all of them. */
    function issuePicker(issues, onChange) {
        var boxes = {};
        issues.forEach(function (issue) {
            var box = el('input', { type: 'checkbox', 'aria-label': 'Move ' + issue.key });
            box.checked = issue.outcome === 'READY';
            box.disabled = !box.checked;
            box.addEventListener('change', update);
            boxes[issue.key] = box;
        });
        var movable = Object.keys(boxes).filter(function (key) { return !boxes[key].disabled; });
        var all = el('input', { type: 'checkbox', 'aria-label': 'Select all issues' });
        all.disabled = !movable.length;
        all.addEventListener('change', function () {
            movable.forEach(function (key) { boxes[key].checked = all.checked; });
            update();
        });

        function selected() {
            return movable.filter(function (key) { return boxes[key].checked; });
        }

        function update() {
            var count = selected().length;
            all.checked = count > 0 && count === movable.length;
            all.indeterminate = count > 0 && count < movable.length;
            onChange(count);
        }

        return { boxes: boxes, all: all, selected: selected, update: update };
    }

    function issueTable(issues, finished, choice) {
        return el('table', { 'class': 'aui' }, [
            el('thead', {}, el('tr', {}, (choice ? [el('th', { scope: 'col' }, choice.all)] : []).concat(['Issue', 'Summary', 'Status', 'Result', 'Reason'].map(function (title) {
                return el('th', { scope: 'col' }, title);
            })))),
            el('tbody', {}, issues.map(function (issue) {
                var outcome = OUTCOMES[issue.outcome];
                var text = finished && issue.outcome === 'SKIPPED' ? 'Not moved' : outcome[0];
                return el('tr', { 'data-issue-key': issue.key, 'data-outcome': issue.outcome }, (choice ? [el('td', {}, choice.boxes[issue.key])] : []).concat([
                    el('td', {}, el('a', { href: AJS.contextPath() + '/browse/' + encodeURIComponent(issue.key) }, issue.key)),
                    el('td', {}, issue.summary || ''),
                    el('td', {}, issue.status || ''),
                    el('td', {}, el('span', { 'class': 'aui-lozenge ' + outcome[1] }, text)),
                    el('td', {}, issue.message || '')
                ]));
            }))
        ]);
    }

    function show(data, transfer) {
        var finished = data.status !== 'PREVIEW';
        var count = function (outcome) {
            return data.issues.filter(function (issue) { return issue.outcome === outcome; }).length;
        };
        var run = el('button', { type: 'button', 'class': 'aui-button aui-button-primary next-stop-run' });
        var choice = finished || !count('READY') ? null : issuePicker(data.issues, function (selected) {
            run.disabled = !selected;
            run.textContent = selected
                ? 'Run now: move ' + selected + (selected === 1 ? ' issue' : ' issues') + ' to ' + data.destination.name
                : 'Select issues to move';
        });
        clear(report);
        report.appendChild(el('h3', {}, (finished ? 'Result: ' : 'Preview: ')
            + data.source.name + ' → ' + data.destination.name));
        if (finished) {
            report.appendChild(message(RESULTS[data.status][0], RESULTS[data.status][1]));
        } else if (!data.issues.length && !data.hiddenIssues) {
            report.appendChild(message('info', RESULTS.NOTHING_TO_MOVE[1]));
        }
        data.warnings.forEach(function (warning) {
            report.appendChild(message('warning', warning));
        });
        if (data.issues.length) {
            report.appendChild(issueTable(data.issues, finished, choice));
        }
        if (count('NOT_SELECTED')) {
            report.appendChild(el('p', {}, 'To move the issues you did not select, choose another destination above and select Preview.'));
        }
        if (choice) {
            choice.update();
            run.addEventListener('click', function () {
                run.disabled = true;
                send('transfers/run', Object.assign({ issueKeys: choice.selected() }, transfer), 'Moving issues…');
            });
            report.appendChild(run);
        }
    }

    /* Selections are locked while a request runs, so the answer always matches what is on screen. */
    function send(path, transfer, progress) {
        generation += 1;
        var current = generation;
        var controls = [source.board, source.sprint, destination.board, destination.sprint, previewButton];
        controls.forEach(function (control) { control.disabled = true; });
        clear(report);
        report.appendChild(el('p', {}, progress));
        request(path, transfer).then(function (data) {
            if (current === generation) {
                show(data, transfer);
            }
        }).catch(showError).then(function () {
            controls.forEach(function (control) { control.disabled = false; });
        });
    }

    form.addEventListener('submit', function (event) {
        event.preventDefault();
        send('transfers/preview', selection(), 'Checking issues…');
    });
    source.board.addEventListener('change', function () {
        // Most transfers stay on one board, so follow the source until a destination is chosen.
        if (!destination.board.value) {
            destination.board.value = source.board.value;
            loadSprints(destination);
        }
        loadSprints(source);
    });
    destination.board.addEventListener('change', function () { loadSprints(destination); });
    source.sprint.addEventListener('change', changed);
    destination.sprint.addEventListener('change', changed);

    loadSprints(source);
    loadSprints(destination);
    request('boards').then(function (boards) {
        var name = function (board) { return board.name; };
        fill(source.board, 'Choose a board', boards, name);
        fill(destination.board, 'Choose a board', boards, name);
        if (!boards.length) {
            showError(new Error('You do not administer any board that uses sprints.'));
            return;
        }
        var wanted = new URLSearchParams(window.location.search).get('boardId');
        if (boards.some(function (board) { return String(board.id) === wanted; })) {
            source.board.value = wanted;
            source.board.dispatchEvent(new Event('change'));
        }
    }).catch(showError);
});
