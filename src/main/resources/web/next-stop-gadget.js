/* The dashboard gadget: shows what a transfer would move. Transfers are only run on the Next Stop page. */
define('next-stop/gadget', ['next-stop/common', 'wrm/context-path'], function (common, contextPath) {
    'use strict';

    var el = common.el;
    var NEXT = 'next';
    var MAX_LISTED = 10;

    function plural(count) {
        return count + (count === 1 ? ' issue' : ' issues');
    }

    function Gadget(API) {
        this.API = API;
        // Changes with every rendering, so that late answers can be recognised.
        this.generation = 0;
    }

    Gadget.prototype.show = function (root, nodes) {
        common.clear(root);
        root.appendChild(el('div', { 'class': 'next-stop-gadget' }, [common.header(false)].concat(nodes)));
        this.API.hideLoadingBar();
        this.API.resize();
    };

    Gadget.prototype.render = function (context, preferences) {
        var self = this;
        var root = window.jQuery(context)[0];
        self.API.initRefresh(preferences, function () { self.load(root, preferences); });
        self.load(root, preferences);
    };

    Gadget.prototype.load = function (root, preferences) {
        var self = this;
        self.generation += 1;
        var current = self.generation;
        var sourceBoard = Number(preferences.sourceBoard);
        var destinationBoard = Number(preferences.destinationBoard);
        self.API.showLoadingBar();
        Promise.all([
            common.request('boards/' + sourceBoard + '/sprints'),
            common.request('boards/' + destinationBoard + '/sprints')
        ]).then(function (sprints) {
            var destination = sprints[1].filter(function (sprint) {
                return preferences.destinationSprint === NEXT
                    ? sprint.state === 'FUTURE'
                    : String(sprint.id) === preferences.destinationSprint;
            })[0];
            if (!destination) {
                throw new Error(preferences.destinationSprint === NEXT
                    ? 'The destination board has no future sprint.'
                    : 'The chosen destination sprint is closed or no longer on this board. Edit the gadget to choose another.');
            }
            var sources = sprints[0].filter(function (sprint) {
                return sprint.state === 'ACTIVE' && sprint.id !== destination.id;
            });
            return Promise.all(sources.map(function (source) {
                var transfer = {
                    sourceBoardId: sourceBoard, sourceSprintId: source.id,
                    rest: { kind: 'SPRINT', boardId: destinationBoard, sprintId: destination.id }
                };
                return Promise.all([
                    common.request('transfers/preview', transfer),
                    common.request('boards/' + sourceBoard + '/sprints/' + source.id + '/plan')
                ]).then(function (answers) {
                    var report = answers[0];
                    var problem = report.targets[0].problem;
                    if (problem) {
                        throw new Error(problem);
                    }
                    return summary(report, transfer, answers[1]);
                });
            }));
        }).then(function (summaries) {
            var nodes = summaries.length ? summaries
                : [common.message('info', 'There is no active sprint to move issues from.')];
            return common.request('boards/' + sourceBoard + '/runs').then(function (runs) {
                return runs.length ? nodes.concat(el('p', { 'class': 'next-stop-last' }, 'Last transfer: ' + runs[0].sprintName + ', '
                    + common.time(runs[0].startedAt) + '. ' + common.runResult(runs[0]) + '.')) : nodes;
            });
        }, function (error) {
            return [common.message('warning', error.message)];
        }).then(function (nodes) {
            if (current === self.generation) {
                self.show(root, nodes);
            }
        });
    };

    function summary(report, transfer, plan) {
        // A saved plan says where the issues will really go, so it replaces the gadget's own destination.
        var nodes = plan.revision ? [
            el('h3', {}, report.source.name),
            el('p', {}, plan.runAt ? [el('strong', {}, 'Moves by itself on ' + common.time(plan.runAt)), ', as planned by ' + plan.savedBy + '.']
                : 'A plan by ' + plan.savedBy + ' is saved. It does not run by itself.')
        ] : readiness(report);
        report.warnings.forEach(function (warning) {
            nodes.push(common.message('warning', warning));
        });
        var query = 'boardId=' + transfer.sourceBoardId + '&sourceSprintId=' + transfer.sourceSprintId
            + '&destinationBoardId=' + transfer.rest.boardId + '&destinationSprintId=' + transfer.rest.sprintId;
        nodes.push(el('p', {}, el('a', { href: contextPath() + '/plugins/servlet/next-stop?' + query },
            plan.revision ? 'Open the plan' : 'Choose issues and move them')));
        return el('div', { 'class': 'next-stop-summary' }, nodes);
    }

    /* What would move to the gadget's destination, and what would not. */
    function readiness(report) {
        var staying = report.issues.filter(function (issue) { return issue.outcome !== 'READY'; });
        var ready = report.issues.length - staying.length;
        var nodes = [
            el('h3', {}, report.source.name + ' → ' + report.targets[0].name),
            el('p', {}, [el('strong', {}, plural(ready)), ' ready to move'])
        ];
        if (staying.length) {
            nodes.push(el('p', {}, plural(staying.length) + ' would stay behind:'));
            nodes.push(el('ul', {}, staying.slice(0, MAX_LISTED).map(function (issue) {
                return el('li', {}, [common.issueLink(issue.key), ' ' + issue.summary + ': ' + issue.message]);
            })));
            if (staying.length > MAX_LISTED) {
                nodes.push(el('p', {}, 'and ' + (staying.length - MAX_LISTED) + ' more'));
            }
        }
        return nodes;
    }

    Gadget.prototype.renderEdit = function (context, preferences) {
        var self = this;
        var root = window.jQuery(context)[0];
        self.generation += 1;
        var current = self.generation;

        function field(name, label) {
            var id = self.API.getGadgetId() + '-' + name;
            var select = el('select', { id: id, name: name, 'class': 'select' });
            return { select: select, node: el('div', { 'class': 'field-group' }, [el('label', { 'for': id }, label), select]) };
        }

        var source = field('sourceBoard', 'From board');
        var destination = field('destinationBoard', 'To board');
        var sprint = field('destinationSprint', 'To sprint');
        var refresh = el('input', { type: 'checkbox', 'class': 'checkbox', id: self.API.getGadgetId() + '-refresh' });
        refresh.checked = preferences.refresh !== 'false';
        var error = el('div', { 'class': 'error', role: 'alert' });
        var save = el('button', { type: 'submit', 'class': 'aui-button aui-button-primary' }, 'Save');
        var cancel = el('button', { type: 'button', 'class': 'aui-button aui-button-link' }, 'Cancel');
        cancel.addEventListener('click', function () { self.API.closeEdit(); });
        var configured = String(preferences.isConfigured) === 'true';
        var form = el('form', { 'class': 'aui' }, [
            source.node, destination.node, sprint.node,
            el('div', { 'class': 'field-group' }, el('div', { 'class': 'checkbox' },
                [refresh, el('label', { 'for': refresh.id }, 'Refresh every 15 minutes')])),
            error,
            el('div', { 'class': 'buttons-container' }, el('div', { 'class': 'buttons' }, configured ? [save, cancel] : [save]))
        ]);

        function update() {
            save.disabled = !(source.select.value && destination.select.value && sprint.select.value);
        }

        function loadSprints(wanted) {
            var boardId = destination.select.value;
            var choices = [{ id: NEXT, name: 'First future sprint (recommended)' }];
            var show = function (sprints) {
                common.fill(sprint.select, 'Choose a sprint', choices.concat(sprints), function (item) {
                    return item.id === NEXT ? item.name : common.sprintLabel(item);
                });
                sprint.select.value = wanted || NEXT;
                // A saved sprint that has closed is not in the list; make the user choose again.
                if (sprint.select.selectedIndex < 0) {
                    sprint.select.value = '';
                }
                update();
            };
            error.textContent = '';
            if (!boardId) {
                show([]);
                return;
            }
            common.fill(sprint.select, 'Loading…', [], String);
            update();
            common.request('boards/' + boardId + '/sprints').then(function (sprints) {
                if (destination.select.value === boardId) {
                    show(sprints);
                }
            }).catch(function (e) {
                if (destination.select.value === boardId) {
                    error.textContent = e.message;
                }
            });
        }

        source.select.addEventListener('change', function () {
            // Most transfers stay on one board, so follow the source until a destination is chosen.
            if (!destination.select.value) {
                destination.select.value = source.select.value;
                loadSprints();
            }
            update();
        });
        destination.select.addEventListener('change', function () { loadSprints(); });
        sprint.select.addEventListener('change', update);
        form.addEventListener('submit', function (event) {
            event.preventDefault();
            save.disabled = true;
            self.API.once('error:preferencesSaved', function () {
                error.textContent = 'Jira could not save the settings.';
                update();
            });
            self.API.savePreferences({
                sourceBoard: source.select.value,
                destinationBoard: destination.select.value,
                destinationSprint: sprint.select.value,
                refresh: refresh.checked ? '15' : 'false'
            });
        });

        self.API.showLoadingBar();
        common.request('boards').then(function (boards) {
            if (current !== self.generation) {
                return;
            }
            if (!boards.length) {
                self.show(root, [common.message('info', 'You do not administer any board that uses sprints.')]);
                return;
            }
            [[source, preferences.sourceBoard], [destination, preferences.destinationBoard]].forEach(function (pair) {
                common.fill(pair[0].select, 'Choose a board', boards, function (board) { return board.name; });
                pair[0].select.value = pair[1] || '';
                if (pair[0].select.selectedIndex < 0) {
                    pair[0].select.value = '';
                }
            });
            loadSprints(preferences.destinationSprint);
            self.show(root, form);
        }).catch(function (e) {
            if (current === self.generation) {
                self.show(root, [common.message('error', e.message)]);
            }
        });
    };

    return Gadget;
});
