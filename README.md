# <picture><source media="(prefers-color-scheme: dark)" srcset="src/main/resources/images/next-stop-logo-dark.svg"><img src="src/main/resources/images/next-stop-logo.svg" alt="Next Stop" height="60"></picture>

> Make sure unfinished work reaches the right destination.

**Next Stop** is a Jira Software Data Center plugin that lets board administrators move the incomplete issues of an active sprint to the sprint they choose,
before Jira closes it.

> [!IMPORTANT]
> Next Stop is built for Jira Software 10.3.26 and tested on that version with PostgreSQL 16. It has not been tested on a cluster with several nodes or with other
> databases. Try it on a test Jira first.

![The Next Stop page: a preview with checkboxes, priority and story points](docs/page.png)

## Why Next Stop?

Jira can move incomplete issues to the backlog instead of the selected next sprint when:

- An auto-managed sprint is closed early.
- The board closing the sprint cannot see every issue in the sprint.
- A sprint appears across multiple boards with different filters.

These behaviors are tracked by Atlassian in:

- [JSWSERVER-26509](https://jira.atlassian.com/browse/JSWSERVER-26509)
- [JSWSERVER-20206](https://jira.atlassian.com/browse/JSWSERVER-20206)

Next Stop moves unfinished work before Jira closes the sprint, so that the issues reach the intended destination.

## Features

- **Preview:** see which issues can move, and why others cannot, before anything changes.
- **Several destinations:** send ticked issues to one sprint, others to another, and everything else to a sprint or the backlog, all in one run. Priority,
  estimates and sorting help to decide.
- **Saved plans:** prepare a plan, and change it until the sprint ends.
- **Scheduled transfers:** let a plan run by itself at a time you choose.
- **History:** see who moved what, when, and why something did not move.
- **Run now:** carry out the plan at once. Every run repeats all checks and reports the result for each issue.
- **Dashboard gadget:** see what is ready to move without opening the board.
- **Across boards:** the destination can be a sprint on another board you administer.

## Installing

1. Download `next-stop-<version>.jar` from the [releases page](https://github.com/garfield-arlene/next-stop/releases), under **Assets**.
2. App uploads must be enabled in Jira. Without shell access to the server, uploading is the only way to install the plugin. Jira 10.3 turns uploads off by
   default, and **Upload app** is then missing. If so, ask whoever runs the server to add the Java option `-Dupm.plugin.upload.enabled=true` on every node and
   restart Jira, as [Atlassian describes](https://support.atlassian.com/jira/kb/how-to-re-enable-plugin-upload-in-jira-data-center/).
3. As a Jira administrator, open **Administration > Manage apps**, choose **Upload app** and select the JAR.

The installed version is shown there, and next to the logo on the Next Stop page and gadget.

## Using Next Stop

Open a Scrum board and choose **Board > Next Stop**, or go to `/plugins/servlet/next-stop`. Choose the sprint to empty and select **Show issues**.

1. Tick issues, choose where they go under **Ticked issues go to**, and select **Send**. Repeat this for other issues and destinations. Sending an issue
   again changes its destination.
2. Under **Everything else goes to**, choose what happens to all other incomplete issues, including any that join the sprint before the run.
3. Check the destinations and the totals below the table, then select **Run now**.

Select **Save plan** to keep the plan for later. Each sprint has one saved plan, shared by the administrators of its board. It opens again whenever someone
shows the sprint's issues, and can be changed or deleted. If someone else changed it in the meantime, your version is not saved over theirs. A run uses up the
saved plan, unless nothing could be moved. Saving does not move anything.

A destination is a sprint on any board you administer, the backlog, or **Stay in this sprint** for exceptions. The table shows each issue's priority and
estimate, using the field the source board estimates with. Select a column heading to sort by it, and again to reverse the order. If a destination cannot be
used, its issues stay in the sprint and are reported, and the other moves still run.

- Jira administrators count as administrators of every board, as they do in Jira itself.
- Issues hidden by the source board's filter are included. Issues outside the destination board's filter are not moved.
- Incomplete issues you cannot see are counted, but not identified or moved.
- Sub-tasks follow their parent and are not listed.

### Scheduling a transfer

The page shows when the sprint ends and how much time is left. Choose a date and time under **Or run it by itself on**, in your browser's time zone,
and select **Save and schedule**. Choose a time at least 10 minutes before the sprint ends: Jira may close an auto-managed sprint as soon as a minute
after its end, and a plan cannot run once its sprint is closed.

- The plan runs within about a minute of that time, on one node of a cluster.
- It runs with the permissions of the person who saved it last, and repeats all checks. If that person can no longer use Jira or lost a permission,
  nothing moves and the history says why.
- If Jira is not running at that time, the plan runs after Jira starts, provided the sprint is still active.
- To change or cancel it, open it from **Scheduled transfers** at the bottom of the page. Running the plan yourself also cancels its schedule.

**Latest transfers from this board** shows the last 20 runs with their results. Runs are kept for a year. Issues you cannot see are counted, but not named.

### Dashboard gadget

Choose **Add gadget** on a dashboard and add **Next Stop**. Select the board to move from, and the board and sprint to move to. **First future sprint** keeps
working from sprint to sprint, so the gadget needs setting up only once. It shows how many issues are ready to move, which would stay behind and why, and
links to the Next Stop page. Once the sprint has a saved plan, the gadget shows when it runs instead. It also shows the last transfer. It never moves issues
itself. Only administrators of both boards see the summary; other people see a message instead.

![The dashboard gadget: issues ready to move and issues that would stay behind](docs/gadget.png)

### REST API

The page uses `/rest/next-stop/1.0`, which always acts as the logged-in user:

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/boards` | Boards the user administers |
| `GET` | `/boards/{boardId}/sprints` | Active and future sprints of a board |
| `POST` | `/transfers/preview` | Show what a transfer would do |
| `POST` | `/transfers/run` | Run the transfer. `?planRevision=` names the saved plan it uses up |
| `GET` | `/boards/{boardId}/sprints/{sprintId}/plan` | The saved plan; empty (204) if there is none |
| `PUT` | `/boards/{boardId}/sprints/{sprintId}/plan` | Save `moves` and `rest`, with `revision` to replace a plan and `runAt` to schedule it |
| `DELETE` | `/boards/{boardId}/sprints/{sprintId}/plan?revision=` | Delete the saved plan |
| `GET` | `/plans/scheduled` | Scheduled plans of all boards the user administers |
| `GET` | `/boards/{boardId}/runs` | The latest 20 runs of a board |
| `GET` | `/boards/{boardId}/runs/{runId}` | A run with the result of each issue |

Both `POST` calls take a plan. `moves` gives issues their own destination, and `rest` is for all other incomplete issues. Without `rest`, those stay.

```json
{
  "sourceBoardId": 1,
  "sourceSprintId": 10,
  "moves": [{ "destination": { "kind": "SPRINT", "boardId": 1, "sprintId": 11 }, "issueKeys": ["ABC-1", "ABC-2"] }],
  "rest": { "kind": "BACKLOG" }
}
```

`kind` is `SPRINT`, `BACKLOG` or `STAY`. `runAt` is a time such as `2027-01-15T16:45:00-08:00`. Version 1 took one destination and `issueKeys` instead.

## Permissions

Only installing the plugin needs a Jira administrator. To move issues, a user must:

- Be an administrator of the source board, and of the board of every destination sprint.
- Have the Manage Sprints permission needed for all sprints involved.
- Be able to see, edit and schedule the issues. Others are skipped and reported.

Jira calls this role **Board administrator**, although teams may call it the board owner. Next Stop acts as the logged-in user and never raises their
permissions.

## How transfers work

For every run, Next Stop:

1. Checks the user, boards, sprints and permissions again.
2. Determines which issues in the source sprint are incomplete, using the source board's columns as Jira does when it completes a sprint.
3. Checks each issue against the user's permissions and, for a sprint, the destination board's filter.
4. Moves the eligible issues one by one with Jira Software's own sprint services, and confirms each move.
5. Reports the result for every issue, and whether the run was completed, partially completed or failed.

A scheduled run goes through the same steps. Only one run at a time can move issues out of a sprint, also in a cluster. Next Stop keeps plans and history in
its own tables. It does not change other tables or the Sprint field directly.

### Boards and sprints

Jira issues do not belong to boards; boards are filtered views of issues. The destination sprint is where issues go. The destination board helps to find that
sprint, decides who may move issues there, and shows whether the issues will be visible on it. An issue outside its filter is not moved, so that it does not
seem to vanish.

## Roadmap

- [x] Scaffold the Jira Data Center plugin
- [x] Board-administrator authorization
- [x] Source and destination selectors
- [x] Transfer preview
- [x] Run now
- [x] Select individual issues, with priority, estimates and sorting
- [x] Dashboard gadget
- [x] Test shared-sprint and cross-board transfers
- [x] Package and validate against Jira 10.3.26
- [x] Document installation and usage
- [x] Several destinations in one run, including the backlog
- [x] Saved plans that can be changed
- [x] Execution history and issue-level results
- [x] Cluster-safe scheduled execution
- [x] Conflict and concurrency protection
- [x] Test permission revocation and disabled users
- [x] Test large sprints (300 issues)
- [ ] Test multi-node clusters

## What Next Stop does not do

- Change board filters, workflows or statuses
- Create destination sprints
- Bypass Jira permissions or run as a system account
- Replace Jira's sprint reports
- Close the source sprint; Jira or a user does that after the transfer
- Support Jira Cloud

## Development

The target is Jira Software Data Center 10.3.26, Java 17 and Atlassian Plugin SDK / AMPS 9.1.3.

Building needs JDK 17 and Maven 3.8 or later:

```bash
mvn -gs scripts/maven-settings.xml package    # build and unit test; the plugin is target/next-stop-<version>.jar
scripts/dev-jira.sh start                     # Jira 10.3.26 with Next Stop on http://localhost:2991/jira (admin / admin)
scripts/dev-jira.sh test                      # integration tests against that Jira; creates projects NSA, NSB and NSC
scripts/dev-jira.sh stop
```

The local Jira needs `javax.transaction:jta:1.0.1B`, whose JAR is no longer in the public Maven repositories. If it is missing from `~/.m2`, take
`lib/jta-1.0.1B.jar` from a Jira 9 installation and install it once:

```bash
mvn install:install-file -Dfile=jta-1.0.1B.jar -DgroupId=javax.transaction -DartifactId=jta -Dversion=1.0.1B -Dpackaging=jar
```

Jira Software's service interfaces are internal and tied to its version, so test explicitly before supporting another Jira release. All use of them is in
`InternalJiraSoftware`; check that class first.

### Checks on GitHub

Every push, including a merge, runs the **Build and release** workflow. It lints the XML files, scripts and Java code (`scripts/checkstyle.xml`), scans for
dependencies with known high or critical vulnerabilities and for committed secrets with Trivy, builds the plugin and runs the unit tests. A release is
published only if all of them pass. The integration tests need a running Jira, so run them locally.

### Releasing

On GitHub, open **Actions > Build and release > Run workflow**, choose the branch, enter a version such as `1.0.0` and run it. This builds and tests the
plugin, creates the tag `v1.0.0` and publishes a release with the JAR. Pushing a tag such as `v1.0.0` does the same. GitHub shows **Run workflow** only once
the workflow is on the default branch.

Leave the version empty to only build. A version such as `1.1.0-rc.1` is published as a pre-release. Running an existing version again rebuilds it from its
tag and replaces its JAR. Every build, released or not, also keeps its JAR as the `next-stop-plugin` artifact of the run.
