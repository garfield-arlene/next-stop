# Next Stop

  > Make sure unfinished work reaches the right destination.

  **Next Stop** is a planned Jira Software Data Center plugin that lets board administrators schedule—or immediately run—the transfer of incomplete issues from
  a closing sprint to a chosen destination sprint.

  > [!IMPORTANT]
  > Next Stop is in early development. Preview and Run Now work on Jira Software 10.3.26. Scheduled transfers and execution history are not implemented yet.

  ## Why Next Stop?

  Jira can move incomplete issues to the backlog instead of the selected next sprint when:

  - An auto-managed sprint is closed early.
  - The board closing the sprint cannot see every issue in the sprint.
  - A sprint appears across multiple boards with different filters.

  These behaviors are tracked by Atlassian in:

  - [JSWSERVER-26509](https://jira.atlassian.com/browse/JSWSERVER-26509)
  - [JSWSERVER-20206](https://jira.atlassian.com/browse/JSWSERVER-20206)

  Next Stop is intended to move unfinished work before Jira closes the source sprint, ensuring that the issues reach the intended destination.

  ## Planned features

  ### Scheduled transfers

  A board administrator will be able to configure:

  - Source board and active sprint
  - Destination board and sprint
  - Transfer date and time
  - Execution timezone
  - Preview of the issues expected to move

  The transfer will execute once at the configured time.

  ### Run now

  Board administrators will also be able to execute a configured transfer immediately.

  Run Now and scheduled transfers will use the same validation and execution pipeline.

  ### Transfer preview

  Before saving or running a transfer, Next Stop will show:

  - Issues considered incomplete
  - Issues eligible for transfer
  - Issues excluded by permissions
  - Issues that do not match the destination board filter
  - Warnings about sprint or board conflicts

  ### Execution history

  Each transfer will produce an audit record containing:

  - Source and destination
  - Scheduled and actual execution times
  - User responsible for the transfer
  - Issues moved successfully
  - Issues skipped or rejected
  - Validation and execution errors

  ## Permissions

  A Jira administrator is required only to install and enable the plugin.

  After installation, Jira board administrators can manage transfers without global Jira administration permissions.

  A user must:

  - Be an administrator of the source board.
  - Be an administrator of the destination board when transferring across boards.
  - Have permission to view and edit the affected issues.
  - Have the Jira permissions required to manage the relevant sprints.

  Jira internally calls this role **Board administrator**, although teams may refer to the role as the board owner.

  Permissions will be checked when a transfer is configured and again when it executes.

  ## Execution identity

  Scheduled transfers will run as the user who created the configuration.

  Next Stop will not silently elevate the user's permissions or perform the transfer as a Jira administrator.

  If the user is disabled or loses the required permissions before execution, the transfer will fail safely and record the reason.

  ## Multi-team support

  Next Stop is intended to support multiple teams on the same Jira instance.

  Each board will have its own:

  - Transfer configurations
  - Schedules
  - Execution history
  - Permission boundaries

  Board administrators will only be able to view and manage configurations for boards they administer.

  Because Jira sprints can appear on multiple boards, Next Stop will identify the sprint's origin board and allow only one pending transfer per source sprint.
  This prevents different teams from scheduling conflicting destinations for the same underlying sprint.

  ## How transfers work

  At execution time, Next Stop will:

  1. Atomically claim the scheduled operation.
  2. Reload the source and destination configuration.
  3. Revalidate the user, boards, sprints, and permissions.
  4. Determine which source-sprint issues are incomplete.
  5. Verify that each issue is eligible for the destination.
  6. Move eligible issues using Jira Software's sprint services.
  7. Record the result for every affected issue.
  8. Mark the operation as completed, partially completed, or failed.

  Incomplete work will be determined using the source board's column configuration, matching Jira's sprint-completion semantics rather than relying only on
  status category.

  ## Safety and reliability

  The planned safeguards include:

  - One execution per schedule across a Jira Data Center cluster
  - Atomic protection against Run Now and scheduled execution colliding
  - Idempotent retries
  - Permission validation at execution time
  - Source and destination sprint-state validation
  - Destination board-filter validation
  - Conflict detection for shared sprints
  - Per-issue results and audit history
  - No direct database modifications
  - No direct rewriting of Jira's Sprint custom field

  ## Board and sprint semantics

  Jira issues do not technically belong to boards. Boards are filtered views of issues.

  Next Stop will therefore store the destination sprint as the actual transfer target. The destination board is used to:

  - Help users select the correct sprint
  - Establish board-administrator authority
  - Validate that transferred issues will appear on the intended board

  An issue that does not match the destination board's filter may be rejected or clearly reported rather than appearing to vanish after transfer.

  ## Technical direction

  The initial target environment is:

  - Jira Software Data Center 10.3.26
  - Java 17
  - Atlassian Plugin SDK / AMPS 9.1.3

  The planned implementation will use:

  - Atlassian Scheduler with cluster-wide, one-time jobs
  - Active Objects for persistent configuration and audit data
  - Jira Software sprint services for issue transfers
  - Board-scoped authorization
  - REST resources and Jira-native UI components

  Jira Software's GreenHopper service interfaces are internal and version-coupled. Compatibility must therefore be tested explicitly before supporting
  additional Jira releases.

  ## Initial scope

  The first release is expected to support:

  - One-time scheduled transfers
  - Immediate execution
  - Active source sprints
  - Existing destination sprints
  - Same-board and authorized cross-board transfers
  - Board-administrator configuration
  - Preview, validation, and audit history

  ## Initial non-goals

  The first release will not:

  - Automatically change board filters
  - Modify workflows or statuses
  - Create destination sprints automatically
  - Bypass Jira permissions
  - Run transfers as an elevated system account
  - Replace Jira's sprint reports
  - Support Jira Cloud
  - Close the source sprint itself

  Jira's existing sprint automation can close the sprint after Next Stop has transferred the unfinished work.

  ## Planned roadmap

  - [x] Scaffold the Jira Data Center plugin
  - [ ] Add persistent transfer configurations
  - [x] Implement board-administrator authorization
  - [x] Add source and destination selectors
  - [x] Implement transfer preview
  - [x] Implement Run Now
  - [x] Select individual issues
  - [x] Add a dashboard gadget
  - [ ] Add cluster-safe scheduled execution
  - [ ] Add conflict and concurrency protection
  - [ ] Add execution history and issue-level results
  - [ ] Test shared-sprint and cross-board scenarios
  - [ ] Test permission revocation and disabled users
  - [ ] Package and validate against Jira 10.3.26
  - [ ] Document installation and usage

  ## Installing

  1. Open the [latest release](https://github.com/garfield-arlene/next-stop/releases/latest) and download `next-stop-<version>.jar` under **Assets**.
  2. In Jira, open **Administration > Manage apps**, choose **Upload app** and select the JAR.

  The installed version is shown there, and next to the logo on the Next Stop page and gadget.

  ## Using Next Stop

  Open a Scrum board and choose **Board > Next Stop**, or go to `/plugins/servlet/next-stop`. Choose the source and destination sprint and select **Preview**.
  The preview shows each issue's priority and estimate, using the field the source board estimates with, and the total of the ticked issues.
  Select a column heading to sort by it, and again to reverse the order.
  Every issue that can move is ticked. Untick those that should stay, then select **Run now**. A run repeats all checks and reports the issues that were not
  moved, with the reason. To send the remaining issues to a different sprint, choose another destination and preview again.

  - Jira administrators count as administrators of every board, as they do in Jira itself.
  - Issues hidden by the source board's filter are included. Issues outside the destination board's filter are not moved.
  - Incomplete issues you cannot see are counted, but not identified or moved.
  - Sub-tasks follow their parent and are not listed.

  ### Dashboard gadget

  Choose **Add gadget** on a dashboard and add **Next Stop**. Select the board to move from, and the board and sprint to move to. **First future sprint** keeps
  working from sprint to sprint, so the gadget needs setting up only once. It shows how many issues are ready to move, which would stay behind and why, and
  links to the Next Stop page. It never moves issues itself. Only administrators of both boards see the summary; other people see a message instead.

  ### REST API

  The page uses `/rest/next-stop/1.0`, which always acts as the logged-in user:

  | Method | Path | Description |
  | --- | --- | --- |
  | `GET` | `/boards` | Boards the user administers |
  | `GET` | `/boards/{boardId}/sprints` | Active and future sprints of a board |
  | `POST` | `/transfers/preview` | Show what a transfer would do |
  | `POST` | `/transfers/run` | Run the transfer |

  Both `POST` calls take `sourceBoardId`, `sourceSprintId`, `destinationBoardId` and `destinationSprintId` as JSON.
  `run` also accepts `issueKeys`, a list of the issues to move. Without it, every eligible issue is moved.

  ## Development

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

  All use of Jira Software's internal services is in `InternalJiraSoftware`; check that class first when supporting another Jira version.

  ### Checks on GitHub

  Every push, including a merge, runs the **Build and release** workflow. It lints the XML files, scripts and Java code (`scripts/checkstyle.xml`), scans for
  dependencies with known high or critical vulnerabilities and for committed secrets with Trivy, builds the plugin and runs the unit tests. A release is
  published only if all of them pass. The integration tests need a running Jira, so run them locally.

  ### Releasing

  On GitHub, open **Actions > Build and release > Run workflow**, choose the branch, enter a version such as `1.0.0` and run it. This builds and tests the
  plugin, creates the tag `v1.0.0` and publishes a release with the JAR. Pushing a tag such as `v1.0.0` does the same. GitHub shows **Run workflow** only once
  the workflow is on the default branch.

  Leave the version empty to only build. A version such as `1.1.0-beta.1` is published as a pre-release. Running an existing version again rebuilds it from its
  tag and replaces its JAR. Every build, released or not, also keeps its JAR as the `next-stop-plugin` artifact of the run.

  ## Project status

  Next Stop is a working name and an early-stage design. APIs, behavior, and scope may change during implementation.
