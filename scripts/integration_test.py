#!/usr/bin/env python3
"""Test Next Stop against a running development Jira.

Creates its own projects (NSA, NSB, NSC), boards and users, and checks every result through Jira's
own REST API. Projects from an earlier run are deleted first, but only if this script created them.
The data of the last run is kept, so it can also be used to try the page by hand.

Usage: integration_test.py [--url URL]      (admin / admin, Python standard library only)
"""
import argparse
import base64
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta

MARKER = "next-stop-test"
PASSWORD = "next-stop"
SCRUM = "com.pyxis.greenhopper.jira:gh-scrum-template"


class Jira:
    def __init__(self, url, user=None, password=None):
        self.url = url
        self.headers = {"Accept": "application/json", "X-Atlassian-Token": "no-check"}
        if user:
            token = base64.b64encode(f"{user}:{password}".encode()).decode()
            self.headers["Authorization"] = "Basic " + token

    def send(self, method, path, body=None):
        """Returns (status, parsed body)."""
        headers = dict(self.headers)
        data = None
        if body is not None:
            data = json.dumps(body).encode()
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(self.url + path, data=data, headers=headers, method=method)
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                status, text = resp.status, resp.read().decode()
        except urllib.error.HTTPError as e:
            status, text = e.code, e.read().decode("utf-8", "replace")
        try:
            return status, json.loads(text) if text.strip() else None
        except ValueError:
            return status, text

    def call(self, method, path, body=None):
        status, result = self.send(method, path, body)
        if status >= 300:
            raise RuntimeError(f"{method} {path} answered {status}: {str(result)[:400]}")
        return result

    # Next Stop
    def plan(self, action, board, sprint, moves=(), rest=None):
        """moves: pairs of a destination and the issues that go there."""
        return self.send("POST", f"/rest/next-stop/1.0/transfers/{action}", {
            "sourceBoardId": board, "sourceSprintId": sprint, "rest": rest,
            "moves": [{"destination": d, "issueKeys": keys} for d, keys in moves]})

    def transfer(self, action, source_board, source, destination_board, destination, issues=None):
        """Sends the given issues, or all, to one sprint."""
        to = sprint_on(destination_board, destination)
        return self.plan(action, source_board, source, *([[], to] if issues is None else [[(to, issues)]]))


BACKLOG = {"kind": "BACKLOG"}


def sprint_on(board, sprint):
    return {"kind": "SPRINT", "boardId": board, "sprintId": sprint}


class Setup:
    """Builds test data as the Jira administrator."""

    def __init__(self, jira):
        self.jira = jira

    def remove_old(self, key):
        status, prop = self.jira.send("GET", f"/rest/api/2/project/{key}/properties/{MARKER}")
        if status == 200:
            self.jira.call("DELETE", f"/rest/api/2/project/{key}")
        elif self.jira.send("GET", f"/rest/api/2/project/{key}")[0] == 200:
            sys.exit(f"Project {key} exists but was not created by this script. Not touching it.")
        # Boards outlive their project, so remove the one that came with it as well.
        self.remove_boards(lambda name: name == f"{key} board")

    def project(self, key, name):
        """Returns the id of the board that comes with the project."""
        self.jira.call("POST", "/rest/api/2/project", {
            "key": key, "name": name, "projectTypeKey": "software", "lead": "admin",
            "projectTemplateKey": SCRUM})
        self.jira.call("PUT", f"/rest/api/2/project/{key}/properties/{MARKER}", True)
        # Found by name: looking boards up by project can miss a project that was just recreated.
        for _ in range(20):
            boards = [b["id"] for b in self.boards() if b["name"] == f"{key} board"]
            if boards:
                return boards[0]
            time.sleep(1)
        raise RuntimeError(f"No board appeared for {key}")

    def boards(self):
        return self.jira.call("GET", "/rest/agile/1.0/board?maxResults=50")["values"]

    def remove_boards(self, matches):
        for board in self.boards():
            if matches(board["name"]):
                self.jira.call("DELETE", f"/rest/agile/1.0/board/{board['id']}")

    def board(self, name, jql):
        filters = self.jira.call("GET", "/rest/api/2/filter/favourite")
        for old in filters:
            if old["name"] == name:
                self.jira.call("DELETE", f"/rest/api/2/filter/{old['id']}")
        created = self.jira.call("POST", "/rest/api/2/filter", {"name": name, "jql": jql, "favourite": True})
        self.jira.call("POST", f"/rest/api/2/filter/{created['id']}/permission", {"type": "authenticated"})
        return self.jira.call("POST", "/rest/agile/1.0/board",
                              {"name": name, "type": "scrum", "filterId": int(created["id"])})["id"]

    def board_admins(self, board, users):
        self.jira.call("PUT", "/rest/greenhopper/1.0/rapidviewconfig/boardadmins",
                       {"id": board, "boardAdmins": {"userKeys": users, "groupKeys": []}})

    def user(self, name):
        """Returns the user's key."""
        status, found = self.jira.send("GET", f"/rest/api/2/user?username={name}")
        if status != 200:
            found = self.jira.call("POST", "/rest/api/2/user", {
                "name": name, "password": PASSWORD, "emailAddress": f"{name}@example.com",
                "displayName": name, "applicationKeys": ["jira-software"]})
        return found["key"]

    def project_admin(self, key, username):
        roles = self.jira.call("GET", f"/rest/api/2/project/{key}/role")
        role = roles["Administrators"].rsplit("/", 1)[1]
        self.jira.call("POST", f"/rest/api/2/project/{key}/role/{role}", {"user": [username]})

    def permission_scheme(self, key, everyone):
        """Gives logged-in users only the listed permissions in the project; Jira admins get more."""
        # Only project administrators get Manage Sprints.
        admins = ["BROWSE_PROJECTS", "CREATE_ISSUES", "EDIT_ISSUES", "SCHEDULE_ISSUES", "TRANSITION_ISSUES",
                  "ADMINISTER_PROJECTS", "DELETE_ISSUES", "ASSIGNABLE_USER"]
        name = "NST " + ("+".join(everyone) or "hidden")
        schemes = self.jira.call("GET", "/rest/api/2/permissionscheme")["permissionSchemes"]
        scheme = next((s for s in schemes if s["name"] == name), None) or self.jira.call(
            "POST", "/rest/api/2/permissionscheme", {"name": name, "permissions": [
                {"holder": {"type": "group", "parameter": "jira-administrators"}, "permission": p} for p in admins
            ] + [{"holder": {"type": "applicationRole"}, "permission": p} for p in everyone] + [
                {"holder": {"type": "projectRole", "parameter": "10002"}, "permission": "MANAGE_SPRINTS_PERMISSION"}]})
        self.jira.call("PUT", f"/rest/api/2/project/{key}/permissionscheme", {"id": scheme["id"]})

    def issue(self, project, summary, kind="Task", parent=None):
        fields = {"project": {"key": project}, "summary": summary, "issuetype": {"name": kind}}
        if parent:
            fields["parent"] = {"key": parent}
        return self.jira.call("POST", "/rest/api/2/issue", {"fields": fields})["key"]

    def transition(self, key, status):
        options = self.jira.call("GET", f"/rest/api/2/issue/{key}/transitions")["transitions"]
        target = next(t for t in options if t["to"]["name"].lower() == status.lower())
        self.jira.call("POST", f"/rest/api/2/issue/{key}/transitions", {"transition": {"id": target["id"]}})

    def sprint(self, board, name, issues=(), active=False, **extra):
        sprint = self.jira.call("POST", "/rest/agile/1.0/sprint", {"name": name, "originBoardId": board})["id"]
        if issues:
            self.jira.call("POST", f"/rest/agile/1.0/sprint/{sprint}/issue", {"issues": list(issues)})
        if active:
            now = datetime.now().astimezone()
            self.jira.call("POST", f"/rest/agile/1.0/sprint/{sprint}", {
                "state": "active", "startDate": stamp(now - timedelta(days=7)),
                "endDate": stamp(now + timedelta(days=7)), **extra})
        return sprint

    def close(self, sprint):
        self.jira.call("POST", f"/rest/agile/1.0/sprint/{sprint}", {"state": "closed"})

    def sprint_of(self, key):
        """The active or future sprint the issue is in, or None for the backlog."""
        # Jira leaves "fields" empty when the issue is in no open sprint.
        fields = self.jira.call("GET", f"/rest/agile/1.0/issue/{key}?fields=sprint")["fields"] or {}
        return (fields.get("sprint") or {}).get("id")


def stamp(moment):
    return moment.strftime("%Y-%m-%dT%H:%M:%S.000%z")


FAILURES = []


def check(what, actual, expected):
    ok = actual == expected
    print(f"  {'ok  ' if ok else 'FAIL'} {what}" + ("" if ok else f"\n       expected {expected}\n       got      {actual}"))
    if not ok:
        FAILURES.append(what)


def outcomes(report):
    return {i["key"]: i["outcome"] for i in report["issues"]} if isinstance(report, dict) and "issues" in report else report


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--url", default="http://localhost:2991/jira")
    url = parser.parse_args().url.rstrip("/")
    if urllib.parse.urlparse(url).hostname not in ("localhost", "127.0.0.1", "::1"):
        sys.exit("This script creates and deletes data. It only runs against a Jira on this machine.")

    admin = Jira(url, "admin", "admin")
    setup = Setup(admin)
    print("Preparing test data ...")
    setup.remove_boards(lambda name: name.startswith("NST "))
    for key in ("NSA", "NSB", "NSC"):
        setup.remove_old(key)
    for scheme in admin.call("GET", "/rest/api/2/permissionscheme")["permissionSchemes"]:
        if scheme["name"].startswith("NST "):
            admin.call("DELETE", f"/rest/api/2/permissionscheme/{scheme['id']}")
    board_a = setup.project("NSA", "Next Stop A")
    board_b = setup.project("NSB", "Next Stop B")
    setup.project("NSC", "Next Stop C")
    lead_key, outsider_key, limited_key = (setup.user(n) for n in ("nst-lead", "nst-outsider", "nst-limited"))
    for project in ("NSA", "NSB"):
        setup.project_admin(project, "nst-lead")
    # Everyone may work on issues and rename sprints, but only project administrators manage sprints.
    setup.permission_scheme("NSA", ["BROWSE_PROJECTS", "CREATE_ISSUES", "EDIT_ISSUES", "SCHEDULE_ISSUES",
                                    "TRANSITION_ISSUES", "EDIT_SPRINT_NAME_AND_GOAL_PERMISSION"])
    setup.board_admins(board_a, [lead_key, limited_key])
    setup.board_admins(board_b, [lead_key])
    lead, outsider, limited = (Jira(url, n, PASSWORD) for n in ("nst-lead", "nst-outsider", "nst-limited"))
    future_a = setup.sprint(board_a, "A next")

    print("Same board")
    todo = setup.issue("NSA", "Not started")
    doing = setup.issue("NSA", "In progress")
    done = setup.issue("NSA", "Finished")
    parent = setup.issue("NSA", "With sub-task <b>& markup</b>", "Story")
    child = setup.issue("NSA", "Sub-task", "Sub-task", parent)
    setup.transition(doing, "In Progress")
    setup.transition(done, "Done")
    current = setup.sprint(board_a, "A current", [todo, doing, done, parent], active=True)
    status, report = lead.transfer("preview", board_a, current, board_a, future_a)
    check("preview lists exactly the incomplete issues", (status, outcomes(report)),
          (200, {todo: "READY", doing: "READY", parent: "READY"}))
    check("preview changes nothing", {setup.sprint_of(k) for k in (todo, doing, done, parent)}, {current})
    for name, user, expected in (("a user who is not board administrator", outsider, 403),
                                 ("a board administrator who may only rename sprints", limited, 403),
                                 ("an anonymous user", Jira(url), 401)):
        for action in ("preview", "run"):
            check(f"{action} is refused for {name}",
                  user.transfer(action, board_a, current, board_a, future_a)[0], expected)
    check("refused runs moved nothing", {setup.sprint_of(k) for k in (todo, doing, parent)}, {current})
    status, report = lead.transfer("run", board_a, current, board_a, future_a)
    check("run completes", (status, report.get("status")), (200, "COMPLETED"))
    check("incomplete issues are in the destination", {setup.sprint_of(k) for k in (todo, doing, parent)}, {future_a})
    check("the sub-task followed its parent", setup.sprint_of(child), future_a)
    check("the finished issue stayed", setup.sprint_of(done), current)
    history = admin.call("GET", f"/rest/api/2/issue/{todo}?expand=changelog")["changelog"]["histories"]
    check("the change is recorded under the user's own name", history[-1]["author"]["name"], "nst-lead")
    check("a second run has nothing to move",
          lead.transfer("run", board_a, current, board_a, future_a)[1].get("status"), "NOTHING_TO_MOVE")
    setup.close(current)
    check("the issues stay in the destination after the sprint closes",
          {setup.sprint_of(k) for k in (todo, doing, parent)}, {future_a})

    print("Priority and points")
    story, plain = setup.issue("NSA", "Estimated", "Story"), setup.issue("NSA", "Not estimated", "Story")
    admin.call("PUT", f"/rest/api/2/issue/{story}", {"fields": {"priority": {"name": "High"}}})
    admin.call("PUT", f"/rest/agile/1.0/issue/{story}/estimation?boardId={board_a}", {"value": "2.5"})
    current = setup.sprint(board_a, "A current 1a", [story, plain], active=True)
    status, report = lead.transfer("preview", board_a, current, board_a, future_a)
    shown = {i["key"]: (i.get("priority"), i.get("estimate")) for i in report["issues"]}
    check("the preview shows the board's estimate and the priority", (report.get("estimateName"), shown),
          ("Story Points", {story: ("High", 2.5), plain: ("Medium", None)}))
    setup.close(current)

    print("Selected issues")
    later_a = setup.sprint(board_a, "A after next")
    one, two, three = (setup.issue("NSA", f"Choice {n}") for n in (1, 2, 3))
    current = setup.sprint(board_a, "A current 1b", [one, two, three], active=True)
    check("an empty selection is refused", lead.transfer("run", board_a, current, board_a, future_a, [])[0], 400)
    status, report = lead.transfer("run", board_a, current, board_a, future_a, [one])
    check("only the selected issue is reported as moved", (report.get("status"), outcomes(report)),
          ("COMPLETED", {one: "MOVED", two: "STAYS", three: "STAYS"}))
    check("only the selected issue moved", [setup.sprint_of(k) for k in (one, two, three)], [future_a, current, current])
    status, report = lead.transfer("run", board_a, current, board_a, later_a, [two, done])
    check("another issue goes to another sprint; one outside the sprint is not moved",
          (report.get("status"), outcomes(report)),
          ("PARTIALLY_COMPLETED", {two: "MOVED", three: "STAYS", done: "SKIPPED"}))
    check("each issue is in its own sprint", [setup.sprint_of(k) for k in (one, two, three)], [future_a, later_a, current])
    setup.close(current)

    print("Several destinations in one plan")
    first, second, extra = (setup.issue("NSA", f"Plan {n}") for n in (1, 2, 3))
    family = setup.issue("NSA", "Plan with sub-task", "Story")
    member = setup.issue("NSA", "Plan sub-task", "Sub-task", family)
    kept = setup.issue("NSA", "Plan stays")
    current = setup.sprint(board_a, "A current 1c", [first, second, extra, family, kept], active=True)
    moves = [(sprint_on(board_a, future_a), [first]), (sprint_on(board_a, later_a), [second]), ({"kind": "STAY"}, [kept])]
    status, report = lead.plan("preview", board_a, current, moves, BACKLOG)
    check("the preview names each destination",
          (status, [t.get("name") for t in report["targets"]], {i["key"]: i.get("target") for i in report["issues"]}),
          (200, ["A next", "A after next", None], {first: 0, second: 1, extra: 2, family: 2, kept: None}))
    # Work that joins the sprint after the plan was made belongs to "everything else".
    late = setup.issue("NSA", "Added later")
    admin.call("POST", f"/rest/agile/1.0/sprint/{current}/issue", {"issues": [late]})
    status, report = lead.plan("run", board_a, current, moves, BACKLOG)
    check("the run completes", (status, report.get("status")), (200, "COMPLETED"))
    check("each issue is where the plan sends it", [setup.sprint_of(k) for k in (first, second, extra, family, late, kept)],
          [future_a, later_a, None, None, None, current])
    check("the sub-task followed its parent to the backlog", setup.sprint_of(member), None)
    unusable = [(sprint_on(board_a, 999999), [kept])]
    status, report = lead.plan("run", board_a, current, unusable, BACKLOG)
    check("issues stay when their destination does not exist",
          (status, outcomes(report), setup.sprint_of(kept)), (200, {kept: "SKIPPED"}, current))
    admin_only = setup.sprint(board_b, "B not for limited")
    setup.board_admins(board_b, [setup.user("admin")])
    status, report = lead.plan("run", board_a, current, [], sprint_on(board_b, admin_only))
    check("issues stay when the user does not administer the destination board",
          (status, outcomes(report), setup.sprint_of(kept)), (200, {kept: "SKIPPED"}, current))
    check("and the sprint's name is not disclosed", "B not for limited" in json.dumps(report), False)
    setup.board_admins(board_b, [lead_key])
    for name, wrong in (("two destinations for one issue", [(BACKLOG, [kept]), (sprint_on(board_a, future_a), [kept])]),
                        ("an unknown kind of destination", [({"kind": "MOON"}, [kept])]),
                        ("a plan that moves nothing", [])):
        check(f"{name} is refused", lead.plan("run", board_a, current, wrong)[0], 400)
    setup.close(current)

    print("Saved plans")
    mover, waiter = setup.issue("NSA", "Saved 1"), setup.issue("NSA", "Saved 2")
    current = setup.sprint(board_a, "A current 1d", [mover, waiter], active=True)
    path = f"/rest/next-stop/1.0/boards/{board_a}/sprints/{current}/plan"
    plan = {"moves": [{"destination": sprint_on(board_a, future_a), "issueKeys": [mover]}], "rest": BACKLOG}
    check("a sprint has no plan at first", lead.send("GET", path), (204, None))
    status, first_save = lead.send("PUT", path, plan)
    check("a plan can be saved", (status, first_save.get("savedBy")), (200, "nst-lead"))
    status, seen = admin.send("GET", path)
    check("another administrator of the board sees it", (status, seen), (200, first_save))
    for name, user, expected in (("a user who is not board administrator", outsider, 403),
                                 ("a board administrator who may only rename sprints", limited, 403),
                                 ("an anonymous user", Jira(url), 401)):
        check(f"{name} can neither see, change nor delete it",
              {user.send(*call)[0] for call in (("GET", path), ("PUT", path, plan),
                                                ("DELETE", f"{path}?revision={seen['revision']}"))}, {expected})
    check("saving moved nothing", {setup.sprint_of(k) for k in (mover, waiter)}, {current})
    check("a second plan for the sprint is refused", admin.send("PUT", path, plan)[0], 409)
    changed = {**plan, "rest": sprint_on(board_a, later_a), "revision": seen["revision"]}
    with ThreadPoolExecutor() as pool:
        answers = list(pool.map(lambda user: user.send("PUT", path, changed)[0], [lead, admin] * 4))
    check("only one of several simultaneous changes is accepted", sorted(answers), [200] + [409] * 7)
    latest = lead.call("GET", path)
    check("the change is saved", latest["rest"]["sprintId"], later_a)
    check("an outdated page cannot delete it", lead.send("DELETE", f"{path}?revision={seen['revision']}")[0], 409)
    check("a plan with an unusable destination is not saved", lead.send(
        "PUT", path, {"revision": latest["revision"], "moves": [], "rest": sprint_on(board_a, 999999)})[0], 400)
    status, report = lead.send("POST", f"/rest/next-stop/1.0/transfers/run?planRevision={latest['revision']}", {
        "sourceBoardId": board_a, "sourceSprintId": current, "moves": latest["moves"], "rest": latest["rest"]})
    check("the saved plan can be run", (status, report.get("status"), setup.sprint_of(mover), setup.sprint_of(waiter)),
          (200, "COMPLETED", future_a, later_a))
    check("and is used up by that", lead.send("GET", path)[0], 204)
    with ThreadPoolExecutor() as pool:
        answers = list(pool.map(lambda user: user.send("PUT", path, plan)[0], [lead, admin] * 4))
    check("only one of several simultaneous first plans is accepted", sorted(answers), [200] + [409] * 7)
    check("it can be deleted", lead.send("DELETE", f"{path}?revision={lead.call('GET', path)['revision']}")[0], 204)
    setup.close(current)

    print("Scheduled plans and history")
    helper_key, leaver_key = setup.user("nst-helper"), setup.user("nst-leaver")
    outcast_key, outcast = setup.user("nst-outcast"), Jira(url, "nst-outcast", PASSWORD)
    admin.call("POST", "/rest/api/2/user/application?username=nst-outcast&applicationKey=jira-software")
    setup.project_admin("NSA", "nst-outcast")
    helper, leaver = Jira(url, "nst-helper", PASSWORD), Jira(url, "nst-leaver", PASSWORD)
    admin.call("PUT", "/rest/api/2/user?username=nst-leaver", {"active": True})
    setup.project_admin("NSA", "nst-helper")
    setup.project_admin("NSA", "nst-leaver")

    def scheduled(title, user, user_key, seconds, destination=None):
        """An issue in an active sprint, with a plan that runs soon. A board can only have one active sprint, so
        each gets its own. Returns the issue, the sprint, the board and the path of the plan."""
        issue = setup.issue("NSA", title)
        board = setup.board(f"NST {title}", f"key = {issue} ORDER BY Rank ASC")
        setup.board_admins(board, [lead_key, user_key])
        sprint = setup.sprint(board, title, [issue], active=True)
        place = f"/rest/next-stop/1.0/boards/{board}/sprints/{sprint}/plan"
        user.call("PUT", place, {"runAt": (datetime.now().astimezone() + timedelta(seconds=seconds)).isoformat(),
                                 "rest": destination or BACKLOG})
        return issue, sprint, board, place

    normal, normal_sprint, normal_board, normal_plan = scheduled("Due", lead, lead_key, 20, sprint_on(board_a, future_a))
    lost, lost_sprint, lost_board, _ = scheduled("Lost permission", helper, helper_key, 20)
    gone, gone_sprint, gone_board, _ = scheduled("Disabled user", leaver, leaver_key, 20)
    closed, closed_sprint, closed_board, _ = scheduled("Closed early", lead, lead_key, 20)
    later, later_sprint, later_board, later_plan = scheduled("Not due yet", lead, lead_key, 3600)
    cancelled, cancelled_sprint, cancelled_board, cancelled_plan = scheduled("Cancelled", lead, lead_key, 20)
    listed = {p["sprintId"] for p in lead.call("GET", "/rest/next-stop/1.0/plans/scheduled")}
    check("scheduled plans are listed for board administrators", {normal_sprint, later_sprint} <= listed, True)
    check("but not for others", outsider.call("GET", "/rest/next-stop/1.0/plans/scheduled"), [])
    check("a time in the past is refused", lead.send("PUT", later_plan, {
        "revision": lead.call("GET", later_plan)["revision"], "runAt": "2020-01-01T00:00:00Z", "rest": BACKLOG})[0], 400)
    lead.call("DELETE", f"{cancelled_plan}?revision={lead.call('GET', cancelled_plan)['revision']}")
    former, former_sprint, former_board, _ = scheduled("Lost access", outcast, outcast_key, 20)
    setup.board_admins(lost_board, [lead_key])
    # The account stays active and keeps its roles, but may no longer use Jira.
    admin.call("DELETE", "/rest/api/2/user/application?username=nst-outcast&applicationKey=jira-software")
    check("a user without access to Jira cannot log in", outcast.send("GET", "/rest/api/2/myself")[0], 401)
    admin.call("PUT", "/rest/api/2/user?username=nst-leaver", {"active": False})
    setup.close(closed_sprint)
    expected = {normal_board: "COMPLETED", lost_board: "NOT_RUN", gone_board: "NOT_RUN", closed_board: "NOT_RUN",
                former_board: "NOT_RUN"}

    def latest(board):
        return next(iter(lead.call("GET", f"/rest/next-stop/1.0/boards/{board}/runs")), {})

    print("  waiting for the next check for due plans, at most a minute ...")
    for _ in range(45):
        time.sleep(2)
        runs = {board: latest(board) for board in expected}
        if not {r.get("status") for r in runs.values()} & {None, "RUNNING"}:
            break
    check("due plans ran, or say why not", {b: r.get("status") for b, r in runs.items()}, expected)
    check("the issue moved by itself", setup.sprint_of(normal), future_a)
    changes = admin.call("GET", f"/rest/api/2/issue/{normal}?expand=changelog")["changelog"]["histories"]
    check("under the name of the user who saved the plan", changes[-1]["author"]["name"], "nst-lead")
    check("nothing moved for users who lost their permission, account or access",
          [setup.sprint_of(lost), setup.sprint_of(gone), setup.sprint_of(former)], [lost_sprint, gone_sprint, former_sprint])
    print(f"  reasons: {[runs[b]['message'] for b in (lost_board, gone_board, closed_board, former_board)]}")
    check("a plan runs only once", lead.send("GET", normal_plan)[0], 204)
    check("plans that are not due or were cancelled did not run",
          [setup.sprint_of(later), setup.sprint_of(cancelled), latest(later_board), latest(cancelled_board)],
          [later_sprint, cancelled_sprint, {}, {}])
    history = f"/rest/next-stop/1.0/boards/{normal_board}/runs"
    details = lead.call("GET", f"{history}/{runs[normal_board]['id']}")
    check("the history lists each issue", [(i["key"], i["summary"], i["outcome"]) for i in details["issues"]],
          [(normal, "Due", "MOVED")])
    check("the history is refused for others",
          {outsider.send("GET", p)[0] for p in (history, f"{history}/{details['id']}")}, {403})
    check("ids that are too large are not found", [lead.send("GET", f"{history}/99999999999")[0],
                                                     lead.send("DELETE", f"{later_plan}?revision=99999999999")[0]], [404, 409])
    check("an overlong issue key is refused",
          lead.plan("preview", normal_board, normal_sprint, [(BACKLOG, ["X" * 300])])[0], 400)
    revision = lead.call("GET", later_plan)["revision"]
    lead.headers["Access-Control-Request-Method"] = "DELETE"
    lead.headers["Origin"] = "http://other.example"
    check("an OPTIONS request changes nothing", (lead.send("OPTIONS", f"{later_plan}?revision={revision}")[0] >= 400,
                                                 admin.call("GET", later_plan)["revision"]), (True, revision))
    del lead.headers["Access-Control-Request-Method"], lead.headers["Origin"]
    crowded = [setup.issue("NSA", f"Crowd {n}") for n in range(8)]
    busy = setup.sprint(board_a, "Two runs at once", crowded, active=True)
    with ThreadPoolExecutor() as pool:
        answers = list(pool.map(lambda place: lead.plan("run", board_a, busy, [], place)[0],
                                [BACKLOG, sprint_on(board_a, future_a)]))
    check("two runs of a sprint do not overlap", sorted(answers) in ([200, 409], [200, 200]), True)
    check("and all issues went to the same place", len({setup.sprint_of(k) for k in crowded}), 1)
    lead.call("DELETE", f"{later_plan}?revision={lead.call('GET', later_plan)['revision']}")
    for sprint in (normal_sprint, lost_sprint, gone_sprint, former_sprint, later_sprint, cancelled_sprint, busy):
        setup.close(sprint)

    print("Boards and sprints")
    names = lambda user: {b["id"] for b in user.call("GET", "/rest/next-stop/1.0/boards")}
    check("a lead sees the boards they administer", {board_a, board_b} <= names(lead), True)
    check("other users see none", names(outsider), set())
    check("sprints of a foreign board are refused",
          outsider.send("GET", f"/rest/next-stop/1.0/boards/{board_a}/sprints")[0], 403)
    check("an unknown board is not found", lead.transfer("run", 999999, current, board_a, future_a)[0], 404)
    check("a closed source sprint is refused", lead.transfer("run", board_a, current, board_a, future_a)[0], 400)
    check("a missing field is refused", lead.send("POST", "/rest/next-stop/1.0/transfers/run", {})[0], 400)

    print("Across boards")
    joint = setup.board("NST joint", "project = NSA OR project = NSB ORDER BY Rank ASC")
    setup.board_admins(joint, [lead_key])
    future_b = setup.sprint(board_b, "B next")
    future_joint = setup.sprint(joint, "Joint next")
    crossing = setup.issue("NSA", "Crossing")
    current = setup.sprint(board_a, "A current 2", [crossing], active=True)
    status, report = lead.transfer("run", board_a, current, board_b, future_b)
    check("an issue outside the destination's filter is not moved",
          (report.get("status"), outcomes(report), setup.sprint_of(crossing)),
          ("FAILED", {crossing: "SKIPPED"}, current))
    status, report = lead.transfer("run", board_a, current, joint, future_joint)
    check("an issue inside the destination's filter is moved",
          (report.get("status"), setup.sprint_of(crossing)), ("COMPLETED", future_joint))
    setup.close(current)

    print("Shared sprint and board filters (JSWSERVER-20206)")
    bugs_only = setup.board("NST bugs", "project = NSA AND issuetype = Bug ORDER BY Rank ASC")
    setup.board_admins(bugs_only, [lead_key])
    bug, task = setup.issue("NSA", "Visible on the bug board", "Bug"), setup.issue("NSA", "Not on the bug board")
    current = setup.sprint(board_a, "A current 3", [bug, task], active=True)
    status, report = lead.transfer("run", bugs_only, current, board_a, future_a)
    check("issues hidden by the source board's filter are moved too",
          (status, outcomes(report)), (200, {bug: "MOVED", task: "MOVED"}))
    setup.close(current)
    check("and stay there after closing", {setup.sprint_of(bug), setup.sprint_of(task)}, {future_a})

    print("Issues the user cannot see or edit")
    everything = setup.board("NST everything", "project in (NSA, NSC) ORDER BY Rank ASC")
    setup.board_admins(everything, [lead_key])
    mine, foreign = setup.issue("NSA", "Mine"), setup.issue("NSC", "Secret summary")
    current = setup.sprint(board_a, "A current 4", [mine, foreign], active=True)
    future_all = setup.sprint(board_a, "A later")
    setup.permission_scheme("NSC", [])
    status, report = lead.transfer("preview", board_a, current, board_a, future_all)
    check("a hidden issue is counted", (status, outcomes(report), report.get("hiddenIssues")),
          (200, {mine: "READY"}, 1))
    check("but not named", foreign in json.dumps(report) or "Secret" in json.dumps(report), False)
    setup.permission_scheme("NSC", ["BROWSE_PROJECTS"])
    status, report = lead.transfer("run", board_a, current, board_a, future_all)
    check("a read-only issue is skipped and the rest moved", (report.get("status"), outcomes(report)),
          ("PARTIALLY_COMPLETED", {mine: "MOVED", foreign: "SKIPPED"}))
    check("Jira agrees", (setup.sprint_of(mine), setup.sprint_of(foreign)), (future_all, current))
    setup.close(current)

    print("Leaving a sprint to try by hand")
    setup.sprint(board_a, "A current 5", [setup.issue("NSA", s) for s in ("Try me", "Try me too", "Or me", "Me last")], active=True)
    print(f"  {url}/plugins/servlet/next-stop?boardId={board_a}")

    print(f"\n{len(FAILURES)} check(s) failed." if FAILURES else "\nAll checks passed.")
    sys.exit(1 if FAILURES else 0)


if __name__ == "__main__":
    main()
