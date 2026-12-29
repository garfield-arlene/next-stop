/* The Next Stop page: choose two sprints, preview the transfer, select issues, run it. */
AJS.toInit(function () {
    'use strict';

    var root = document.getElementById('next-stop');
    if (!root) {
        return;
    }
    var common = require('next-stop/common');
    var el = common.el;
    var clear = common.clear;
    var request = common.request;
    var message = common.message;
    var fill = common.fill;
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
    // The chosen column, kept from the preview to the result and to the next preview. Null for Jira's order.
    var sorting = null;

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

    var source = picker('source', 'From');
    var destination = picker('destination', 'To');
    var previewButton = el('button', { type: 'submit', 'class': 'aui-button aui-button-primary' }, 'Preview');
    var form = el('form', { 'class': 'aui' }, [
        el('div', { 'class': 'next-stop-groups' }, [source.node, destination.node]),
        previewButton
    ]);
    var report = el('div', { 'class': 'next-stop-report', 'aria-live': 'polite' });
    root.appendChild(el('h2', {}, common.logo()));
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

    function has(items, id) {
        return items.some(function (item) { return String(item.id) === id; });
    }

    /* Selects the wanted sprint, if the board has it. */
    function loadSprints(side, wanted) {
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
            fill(side.sprint, usable.length ? 'Choose a sprint' : none, usable, common.sprintLabel);
            side.sprint.disabled = !usable.length;
            if (side === source && usable.length === 1) {
                side.sprint.value = String(usable[0].id);
            }
            if (has(usable, wanted)) {
                side.sprint.value = wanted;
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
            onChange(selected());
        }

        return { boxes: boxes, all: all, selected: selected, update: update };
    }

    /* Adds up estimates without showing rounding errors such as 0.30000000000000004. */
    function total(issues) {
        return Number(issues.reduce(function (sum, issue) { return sum + (issue.estimate || 0); }, 0).toFixed(2));
    }

    /* The columns of the issue table: what to show, what to sort by, and whether to start with the largest. */
    function columns(finished, estimateName) {
        function label(issue) {
            return finished && issue.outcome === 'SKIPPED' ? 'Not moved' : OUTCOMES[issue.outcome][0];
        }
        function text(name) {
            return { show: function (issue) { return issue[name] || ''; }, by: function (issue) { return issue[name]; } };
        }
        var all = [
            { title: 'Issue', show: function (issue) { return common.issueLink(issue.key); }, by: function (issue) { return issue.key; } },
            Object.assign({ title: 'Summary' }, text('summary')),
            // Jira numbers priorities from the most important, so this puts the highest first.
            { title: 'Priority', show: text('priority').show, by: function (issue) { return issue.priorityOrder; } }
        ];
        if (estimateName) {
            all.push({
                title: estimateName,
                show: function (issue) { return typeof issue.estimate === 'number' ? String(total([issue])) : '–'; },
                by: function (issue) { return issue.estimate; },
                largestFirst: true
            });
        }
        return all.concat([
            Object.assign({ title: 'Status' }, text('status')),
            {
                title: 'Result',
                show: function (issue) { return el('span', { 'class': 'aui-lozenge ' + OUTCOMES[issue.outcome][1] }, label(issue)); },
                by: label
            },
            Object.assign({ title: 'Reason' }, text('message'))
        ]);
    }

    /* Sorts by a column. Issues without a value come last in both directions; equal ones keep their order. */
    function sorted(issues, column, descending) {
        function missing(value) {
            return value === undefined || value === null || value === '';
        }
        return issues.slice().sort(function (a, b) {
            var x = column.by(a);
            var y = column.by(b);
            if (missing(x) || missing(y)) {
                return Number(missing(x)) - Number(missing(y));
            }
            // "numeric" puts NSA-9 before NSA-10.
            var order = typeof x === 'number' ? x - y : x.localeCompare(y, undefined, { numeric: true, sensitivity: 'base' });
            return descending ? -order : order;
        });
    }

    function issueTable(issues, finished, choice, estimateName) {
        var body = el('tbody');
        var rows = {};
        var all = columns(finished, estimateName);
        var headings = all.map(function (column) {
            var button = el('button', { type: 'button', 'class': 'next-stop-sort' }, column.title);
            button.addEventListener('click', function () {
                sorting = sorting && sorting.title === column.title
                    ? { title: column.title, descending: !sorting.descending }
                    : { title: column.title, descending: !!column.largestFirst };
                arrange();
            });
            return el('th', { scope: 'col' }, button);
        });
        issues.forEach(function (issue) {
            var cells = all.map(function (column) { return el('td', {}, column.show(issue)); });
            rows[issue.key] = el('tr', { 'data-issue-key': issue.key, 'data-outcome': issue.outcome },
                (choice ? [el('td', {}, choice.boxes[issue.key])] : []).concat(cells));
        });

        /* Moves the existing rows, so ticks are kept. */
        function arrange() {
            var current = null;
            all.forEach(function (column, index) {
                var active = !!sorting && sorting.title === column.title;
                current = active ? column : current;
                headings[index].setAttribute('aria-sort',
                    !active ? 'none' : sorting.descending ? 'descending' : 'ascending');
            });
            (current ? sorted(issues, current, sorting.descending) : issues).forEach(function (issue) {
                body.appendChild(rows[issue.key]);
            });
        }

        arrange();
        return el('table', { 'class': 'aui' }, [
            el('thead', {}, el('tr', {}, (choice ? [el('th', { scope: 'col' }, choice.all)] : []).concat(headings))),
            body
        ]);
    }

    function show(data, transfer) {
        var finished = data.status !== 'PREVIEW';
        var count = function (outcome) {
            return data.issues.filter(function (issue) { return issue.outcome === outcome; }).length;
        };
        var run = el('button', { type: 'button', 'class': 'aui-button aui-button-primary next-stop-run' });
        var sum = el('p', { 'class': 'next-stop-total' });
        var choice = finished || !count('READY') ? null : issuePicker(data.issues, function (keys) {
            var selected = keys.length;
            if (data.estimateName) {
                sum.textContent = data.estimateName + ' selected: ' + total(data.issues.filter(function (issue) {
                    return keys.indexOf(issue.key) >= 0;
                }));
            }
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
            report.appendChild(issueTable(data.issues, finished, choice, data.estimateName));
        }
        if (count('NOT_SELECTED')) {
            report.appendChild(el('p', {}, 'To move the issues you did not select, choose another destination above and select Preview.'));
        }
        if (choice) {
            choice.update();
            if (data.estimateName) {
                report.appendChild(sum);
            }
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
        // The Board menu gives the source board; the dashboard gadget gives all four.
        var wanted = new URLSearchParams(window.location.search);
        if (has(boards, wanted.get('boardId'))) {
            source.board.value = wanted.get('boardId');
            destination.board.value = has(boards, wanted.get('destinationBoardId'))
                ? wanted.get('destinationBoardId') : source.board.value;
            loadSprints(source, wanted.get('sourceSprintId'));
            loadSprints(destination, wanted.get('destinationSprintId'));
        }
    }).catch(showError);
});
