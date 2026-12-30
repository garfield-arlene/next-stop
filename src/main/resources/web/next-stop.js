/* The Next Stop page: choose a sprint, give its unfinished issues one or more destinations, run the plan. */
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
    var SPRINT_COLORS = 5;
    // The color of each sprint, by id. Kept while the page is open, so that changing the plan does not change colors.
    var colors = {};
    var RESULTS = {
        COMPLETED: ['success', 'All issues in the plan were moved.'],
        PARTIALLY_COMPLETED: ['warning', 'Some issues were moved. The others stayed where they were.'],
        NOTHING_TO_MOVE: ['info', 'There were no incomplete issues to move.'],
        FAILED: ['error', 'No issues were moved.']
    };
    var STAY = 'STAY';
    var BACKLOG = 'BACKLOG';
    // Changes with every new selection or request, so that late answers can be recognised.
    var generation = 0;
    // The chosen column, kept from the preview to the result and to the next preview. Null for Jira's order.
    var sorting = null;

    function picker(name, second) {
        var board = el('select', { id: 'next-stop-' + name + '-board', 'class': 'select' });
        var target = el('select', { id: 'next-stop-' + name + '-sprint', 'class': 'select' });
        return {
            board: board,
            sprint: target,
            nodes: [
                el('div', {}, [el('label', { 'for': board.id }, 'Board'), board]),
                el('div', {}, [el('label', { 'for': target.id }, second), target])
            ]
        };
    }

    function panel(name, title, children) {
        return el('div', { 'class': 'next-stop-side', role: 'group', 'aria-labelledby': 'next-stop-' + name },
            [el('h3', { id: 'next-stop-' + name }, title), el('div', { 'class': 'next-stop-fields' }, children)]);
    }

    var source = picker('source', 'Sprint');
    var chosen = picker('chosen', 'Destination');
    var rest = picker('rest', 'Destination');
    var showButton = el('button', { type: 'submit', 'class': 'aui-button aui-button-primary' }, 'Show issues');
    var sendButton = el('button', { type: 'button', 'class': 'aui-button next-stop-send' }, 'Send');
    var form = el('form', { 'class': 'aui' }, panel('source', 'From', source.nodes.concat(showButton)));
    // Kept outside the report, so that the choices survive when the issues are shown again.
    var chosenPanel = panel('chosen', 'Ticked issues go to', chosen.nodes.concat(sendButton));
    var destinations = el('form', { 'class': 'aui next-stop-groups' },
        [chosenPanel, panel('rest', 'Everything else goes to', rest.nodes)]);
    destinations.hidden = true;
    var report = el('div', { 'class': 'next-stop-report', 'aria-live': 'polite' });
    root.appendChild(common.header(true));
    root.appendChild(el('p', {}, 'Move the incomplete issues of an active sprint to other sprints or the backlog.'));
    root.appendChild(form);
    root.appendChild(destinations);
    root.appendChild(report);

    // Issues with a destination of their own, by key.
    var plan = {};
    // The saved plan of the sprint, or null.
    var saved = null;
    // The plan as it was when it was opened or saved, to recognise unsaved changes. Null while no plan is open.
    var opened = null;
    // The source as it was before a change, to go back to when the user wants to keep the plan.
    var previous = {};
    var ticked = [];

    /* The destination chosen in a picker, or null. */
    function destination(side) {
        var value = side.sprint.value;
        return !value ? null
            : value === STAY || value === BACKLOG ? { kind: value }
            : { kind: 'SPRINT', boardId: Number(side.board.value), sprintId: Number(value) };
    }

    function transfer() {
        var moves = {};
        Object.keys(plan).forEach(function (key) {
            var id = JSON.stringify(plan[key]);
            moves[id] = moves[id] || { destination: plan[key], issueKeys: [] };
            moves[id].issueKeys.push(key);
        });
        return {
            sourceBoardId: Number(source.board.value),
            sourceSprintId: Number(source.sprint.value),
            moves: Object.keys(moves).sort().map(function (id) {
                moves[id].issueKeys.sort();
                return moves[id];
            }),
            rest: destination(rest) || { kind: STAY }
        };
    }

    function snapshot() {
        var current = transfer();
        return JSON.stringify([current.moves, current.rest]);
    }

    function unsaved() {
        return opened !== null && opened !== snapshot();
    }

    /* Whether the open plan may be left: it is saved, or the user does not need it. */
    function mayLeave() {
        return !unsaved() || window.confirm('Your changes to this plan are not saved. Discard them?');
    }

    /* Runs the action, or undoes the change of the source if the user wants to keep the plan. */
    function leaving(action) {
        return function () {
            if (mayLeave()) {
                action();
            } else {
                source.board.value = previous.board;
                source.sprint.value = previous.sprint;
            }
        };
    }

    /* A plan only holds for the sprint it was made for. */
    function sourceChanged() {
        generation += 1;
        plan = {};
        saved = null;
        opened = null;
        clear(report);
        destinations.hidden = true;
        showButton.disabled = !source.sprint.value;
    }

    function updateSend() {
        sendButton.disabled = !ticked.length || !chosen.sprint.value;
        sendButton.textContent = ticked.length ? 'Send ' + plural(ticked.length) : 'Tick issues below';
    }

    function plural(count) {
        return count + (count === 1 ? ' issue' : ' issues');
    }

    function showError(error) {
        clear(report);
        report.appendChild(message('error', error.message));
    }

    function has(items, id) {
        return items.some(function (item) { return String(item.id) === id; });
    }

    /* Selects a value of a saved plan, adding it if it is no longer among the choices. */
    function select(control, value, label) {
        control.value = value;
        if (control.value !== value) {
            control.appendChild(el('option', { value: value }, label));
            control.value = value;
        }
    }

    /*
     * Selects the wanted sprint, if the board has it. If it must be kept, it is selected even when the
     * board does not have it anymore. Resolves when the choices are there.
     */
    function loadSprints(side, wanted, keep) {
        var boardId = side.board.value;
        var done = side === source ? sourceChanged : updateSend;
        fill(side.sprint, boardId ? 'Loading…' : 'Choose a board first', []);
        side.sprint.disabled = true;
        done();
        if (!boardId) {
            return Promise.resolve();
        }
        return request('boards/' + boardId + '/sprints').then(function (sprints) {
            if (side.board.value !== boardId) {
                return;
            }
            var usable = sprints.filter(function (s) {
                return side === source ? s.state === 'ACTIVE' : String(s.id) !== source.sprint.value;
            });
            fill(side.sprint, side === source && !usable.length ? 'No active sprint on this board' : 'Choose…',
                usable, common.sprintLabel);
            if (side !== source) {
                side.sprint.appendChild(el('option', { value: BACKLOG }, 'Backlog'));
                side.sprint.appendChild(el('option', { value: STAY }, 'Stay in this sprint'));
            }
            side.sprint.disabled = side === source && !usable.length;
            side.sprint.value = side === rest ? STAY : side === source && usable.length === 1 ? String(usable[0].id) : '';
            if (wanted === BACKLOG || wanted === STAY || has(usable, wanted)) {
                side.sprint.value = wanted;
            } else if (keep) {
                select(side.sprint, wanted, 'Unavailable sprint');
            }
            done();
        }).catch(function (error) {
            if (side.board.value === boardId) {
                fill(side.sprint, 'Sprints could not be loaded', []);
                if (keep) {
                    select(side.sprint, wanted, 'Unavailable sprint');
                    side.sprint.disabled = false;
                } else {
                    showError(error);
                }
            }
        });
    }

    /* A checkbox per issue and one in the heading for all of them. */
    function issuePicker(issues) {
        var boxes = {};
        issues.forEach(function (issue) {
            var box = el('input', { type: 'checkbox', 'aria-label': 'Select ' + issue.key });
            box.addEventListener('change', update);
            boxes[issue.key] = box;
        });
        var keys = Object.keys(boxes);
        var all = el('input', { type: 'checkbox', 'aria-label': 'Select all issues' });
        all.addEventListener('change', function () {
            keys.forEach(function (key) { boxes[key].checked = all.checked; });
            update();
        });

        function update() {
            ticked = keys.filter(function (key) { return boxes[key].checked; });
            all.checked = ticked.length > 0 && ticked.length === keys.length;
            all.indeterminate = ticked.length > 0 && ticked.length < keys.length;
            updateSend();
        }

        update();
        return { boxes: boxes, all: all };
    }

    /* Adds up estimates without showing rounding errors such as 0.30000000000000004. */
    function total(issues) {
        return Number(issues.reduce(function (sum, issue) { return sum + (issue.estimate || 0); }, 0).toFixed(2));
    }

    function targetName(target) {
        return target.kind === BACKLOG ? 'backlog' : target.name || 'Unavailable sprint';
    }

    /* The style of a destination: one for the backlog, and one per sprint until they run out and repeat. */
    function color(target) {
        if (target.kind === BACKLOG) {
            return 'next-stop-backlog';
        }
        if (!(target.sprintId in colors)) {
            colors[target.sprintId] = Object.keys(colors).length % SPRINT_COLORS + 1;
        }
        return 'next-stop-sprint-' + colors[target.sprintId];
    }

    function lozenge(style, text) {
        return el('span', { 'class': 'aui-lozenge next-stop-result ' + style }, text);
    }

    /* Problems stand out from the destinations: they look the same wherever the issue was to go. */
    function style(issue, data) {
        return { STAYS: 'next-stop-stay', SKIPPED: 'aui-lozenge-moved', FAILED: 'aui-lozenge-error' }[issue.outcome]
            || color(data.targets[issue.target]);
    }

    /* What happens to an issue, in words that include where it goes. */
    function label(issue, data) {
        if (issue.outcome === 'STAYS') {
            return (data.status === 'PREVIEW' ? 'Stay in ' : 'Stayed in ') + data.source.name;
        }
        var start = { READY: 'Move to ', MOVED: 'Moved to ', FAILED: 'Not moved to ',
            SKIPPED: data.status === 'PREVIEW' ? 'Cannot move to ' : 'Not moved to ' }[issue.outcome];
        return start + targetName(data.targets[issue.target]);
    }

    /* The columns of the issue table: what to show, what to sort by, and whether to start with the largest. */
    function columns(data) {
        var estimateName = data.estimateName;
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
                show: function (issue) {
                    return lozenge(style(issue, data), label(issue, data));
                },
                by: function (issue) { return label(issue, data); }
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

    function issueTable(data, choice) {
        var issues = data.issues;
        var body = el('tbody');
        var rows = {};
        var all = columns(data);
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

    /* How much goes where: one line per destination, and one for what stays. */
    function totals(data, finished) {
        function line(look, name, issues) {
            var text = ': ' + plural(issues.length);
            if (data.estimateName) {
                text += ', ' + data.estimateName + ' ' + total(issues);
            }
            return el('li', {}, [lozenge(look, name), text]);
        }
        var moving = finished ? 'MOVED' : 'READY';
        var lines = data.targets.map(function (target, index) {
            return line(color(target), (finished ? 'Moved to ' : 'Move to ') + targetName(target), data.issues.filter(function (issue) {
                return issue.target === index && issue.outcome === moving;
            }));
        });
        var staying = data.issues.filter(function (issue) { return issue.outcome !== moving && issue.summary; });
        if (staying.length) {
            lines.push(line('next-stop-stay', (finished ? 'Stayed in ' : 'Stay in ') + data.source.name, staying));
        }
        return el('ul', { 'class': 'next-stop-totals' }, lines);
    }

    function show(data) {
        var finished = data.status !== 'PREVIEW';
        var ready = data.issues.filter(function (issue) { return issue.outcome === 'READY'; }).length;
        ticked = [];
        clear(report);
        destinations.hidden = finished || !data.issues.length;
        report.appendChild(el('h3', {}, finished ? 'Result: ' + data.source.name : 'Plan for ' + data.source.name));
        if (finished) {
            report.appendChild(message(RESULTS[data.status][0], RESULTS[data.status][1]));
        } else if (!data.issues.length && !data.hiddenIssues) {
            report.appendChild(message('info', 'There are no incomplete issues in this sprint.'));
        }
        data.warnings.forEach(function (warning) {
            report.appendChild(message('warning', warning));
        });
        if (data.issues.length) {
            report.appendChild(issueTable(data, finished ? null : issuePicker(data.issues)));
            report.appendChild(totals(data, finished));
        }
        if (finished) {
            var again = el('button', { type: 'button', 'class': 'aui-button' }, 'Plan the remaining issues');
            again.addEventListener('click', function () { form.requestSubmit(); });
            report.appendChild(again);
        } else if (data.issues.length) {
            var run = el('button', { type: 'button', 'class': 'aui-button aui-button-primary next-stop-run' },
                ready ? 'Run now: move ' + plural(ready) : 'Choose where to send the issues');
            run.disabled = !ready;
            run.addEventListener('click', function () {
                send('transfers/run' + (saved ? '?planRevision=' + saved.revision : ''), 'Moving issues…');
            });
            var save = el('button', { type: 'button', 'class': 'aui-button next-stop-save' }, saved ? 'Save changes' : 'Save plan');
            save.disabled = !data.targets.length || (saved && !unsaved());
            save.addEventListener('click', savePlan);
            var buttons = [run, save];
            if (saved) {
                var remove = el('button', { type: 'button', 'class': 'aui-button aui-button-link next-stop-delete' }, 'Delete saved plan');
                remove.addEventListener('click', deletePlan);
                buttons.push(remove);
            }
            report.appendChild(el('div', { 'class': 'next-stop-actions' }, buttons));
            report.appendChild(el('p', { 'class': 'next-stop-saved' }, savedText()));
        }
    }

    function savedText() {
        var text = saved ? 'Saved by ' + saved.savedBy + ' on ' + new Date(saved.savedAt).toLocaleString() + '.'
            : 'This plan is not saved.';
        return saved && unsaved() ? text + ' You have unsaved changes.' : text;
    }

    function planPath() {
        return 'boards/' + source.board.value + '/sprints/' + source.sprint.value + '/plan';
    }

    /* Changes the saved plan. If that fails, the plan stays on screen with the reason above it. */
    function store(path, body, method, done) {
        [].forEach.call(root.querySelectorAll('button, input, select'), function (control) { control.disabled = true; });
        request(path, body, method).then(function (result) {
            saved = done(result);
            return null;
        }, function (error) {
            return error;
        }).then(function (error) {
            preview(error && message('error', error.message + (error.status === 409
                ? ' Your version is still shown here but is not saved. Select "Show issues" to open the current one.' : '')));
        });
    }

    function savePlan() {
        var current = transfer();
        store(planPath(), { revision: saved && saved.revision, moves: current.moves, rest: current.rest }, 'PUT', function (result) {
            opened = snapshot();
            return result;
        });
    }

    function deletePlan() {
        if (window.confirm('Delete the saved plan? No issues are moved.')) {
            store(planPath() + '?revision=' + saved.revision, undefined, 'DELETE', function () {
                // What is on screen stays, as a plan that is not saved.
                opened = JSON.stringify([[], { kind: STAY }]);
                return null;
            });
        }
    }

    /*
     * Everything is locked while a request runs, so the answer always matches what is on screen.
     * The notice, if any, is shown above the answer.
     */
    function send(path, progress, notice) {
        generation += 1;
        var current = generation;
        var controls = [source.board, source.sprint, showButton, chosen.board, chosen.sprint, sendButton, rest.board, rest.sprint];
        var body = transfer();
        controls.concat([].slice.call(report.querySelectorAll('button, input'))).forEach(function (control) {
            control.disabled = true;
        });
        var status = el('p', {}, progress);
        report.insertBefore(status, report.firstChild);
        request(path, body).then(function (data) {
            if (current === generation) {
                if (data.status !== 'PREVIEW') {
                    plan = {};
                    saved = null;
                    opened = null;
                }
                show(data);
                if (notice) {
                    report.insertBefore(notice, report.firstChild);
                }
            }
        }).catch(showError).then(function () {
            controls.forEach(function (control) { control.disabled = false; });
            updateSend();
        });
    }

    function preview(notice) {
        send('transfers/preview', 'Checking issues…', notice);
    }

    /* Shows the issues with the sprint's saved plan, or with a new one. */
    function open() {
        plan = {};
        saved = null;
        opened = null;
        generation += 1;
        var current = generation;
        clear(report);
        report.appendChild(el('p', {}, 'Loading the plan…'));
        showButton.disabled = true;
        // The gadget's destination is a suggestion for a new plan.
        var suggested = firstRest;
        firstRest = null;
        request(planPath()).then(function (result) {
            if (current !== generation) {
                return null;
            }
            chosen.board.value = chosen.board.value || source.board.value;
            var wanted = suggested;
            var keep = false;
            if (result.revision) {
                saved = result;
                saved.moves.forEach(function (move) {
                    move.issueKeys.forEach(function (key) { plan[key] = compact(move.destination); });
                });
                keep = saved.rest.kind === 'SPRINT';
                wanted = keep ? String(saved.rest.sprintId) : saved.rest.kind;
                select(rest.board, keep ? String(saved.rest.boardId) : source.board.value, 'Unavailable board');
            } else if (!suggested) {
                rest.board.value = source.board.value;
            }
            // The sprint being emptied must not be offered as a destination, so load the choices only now.
            return Promise.all([loadSprints(chosen, chosen.sprint.value), loadSprints(rest, wanted, keep)]).then(function () {
                opened = snapshot();
                preview();
            });
        }).catch(function (error) {
            if (current === generation) {
                showError(error);
                showButton.disabled = false;
            }
        });
    }

    /* A destination as this page writes it, so that saved and new ones can be compared. */
    function compact(to) {
        return to.kind === 'SPRINT' ? { kind: to.kind, boardId: to.boardId, sprintId: to.sprintId } : { kind: to.kind };
    }

    form.addEventListener('submit', function (event) {
        event.preventDefault();
        if (mayLeave()) {
            open();
        }
    });
    window.addEventListener('beforeunload', function (event) {
        if (unsaved()) {
            event.preventDefault();
            event.returnValue = '';
        }
    });
    destinations.addEventListener('submit', function (event) { event.preventDefault(); });
    sendButton.addEventListener('click', function () {
        var to = destination(chosen);
        ticked.forEach(function (key) { plan[key] = to; });
        preview();
    });
    [source.board, source.sprint].forEach(function (control) {
        control.addEventListener('focus', function () {
            previous = { board: source.board.value, sprint: source.sprint.value };
        });
    });
    source.board.addEventListener('change', leaving(function () {
        // Most transfers stay on one board, so the destinations start on the new board.
        chosen.board.value = '';
        rest.board.value = '';
        loadSprints(source);
    }));
    source.sprint.addEventListener('change', leaving(sourceChanged));
    chosen.board.addEventListener('change', function () { loadSprints(chosen); });
    chosen.sprint.addEventListener('change', updateSend);
    rest.board.addEventListener('change', function () { loadSprints(rest).then(function () { preview(); }); });
    rest.sprint.addEventListener('change', function () { preview(); });

    // The gadget's destination, until the issues are shown for the first time.
    var firstRest = null;
    loadSprints(source);
    request('boards').then(function (boards) {
        [source, chosen, rest].forEach(function (side) {
            fill(side.board, 'Choose a board', boards, function (board) { return board.name; });
        });
        if (!boards.length) {
            showError(new Error('You do not administer any board that uses sprints.'));
            return;
        }
        // The Board menu gives the source board; the dashboard gadget gives all four.
        var wanted = new URLSearchParams(window.location.search);
        if (has(boards, wanted.get('boardId'))) {
            source.board.value = wanted.get('boardId');
            if (has(boards, wanted.get('destinationBoardId'))) {
                rest.board.value = wanted.get('destinationBoardId');
                firstRest = wanted.get('destinationSprintId');
            }
            loadSprints(source, wanted.get('sourceSprintId')).then(function () {
                if (source.sprint.value) {
                    form.requestSubmit();
                }
            });
        }
    }).catch(showError);
});
