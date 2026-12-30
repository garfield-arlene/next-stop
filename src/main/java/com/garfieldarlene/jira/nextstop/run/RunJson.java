package com.garfieldarlene.jira.nextstop.run;

import com.atlassian.jira.util.json.JSONArray;
import com.atlassian.jira.util.json.JSONException;
import com.atlassian.jira.util.json.JSONObject;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.Target;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;

import java.util.ArrayList;
import java.util.List;

/**
 * The form in which the results of a run are stored. Leaves out what people may be allowed to see at the
 * time of the run but not when they look at the history, such as summaries.
 */
record RunJson(List<Target> targets, List<RunIssue> issues, long hiddenIssues) {

    static String write(TransferReport report) {
        try {
            JSONArray targets = new JSONArray();
            for (Target target : report.targets()) {
                targets.put(new JSONObject().put("kind", target.kind().name()).putOpt("board", target.boardId())
                    .putOpt("sprint", target.sprintId()).putOpt("name", target.name()).putOpt("problem", target.problem()));
            }
            JSONArray issues = new JSONArray();
            for (IssueResult issue : report.issues()) {
                issues.put(new JSONObject().put("key", issue.key()).put("outcome", issue.outcome().name())
                    .putOpt("target", issue.target()).putOpt("message", issue.message()));
            }
            return new JSONObject().put("targets", targets).put("issues", issues).put("hidden", report.hiddenIssues()).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static RunJson read(String json) {
        if (json == null) {
            return new RunJson(List.of(), List.of(), 0);
        }
        try {
            JSONObject report = new JSONObject(json);
            List<Target> targets = new ArrayList<>();
            for (JSONObject target : objects(report.getJSONArray("targets"))) {
                targets.add(new Target(Destination.Kind.valueOf(target.getString("kind")),
                    target.has("board") ? target.getLong("board") : null,
                    target.has("sprint") ? target.getLong("sprint") : null, text(target, "name"), text(target, "problem")));
            }
            List<RunIssue> issues = new ArrayList<>();
            for (JSONObject issue : objects(report.getJSONArray("issues"))) {
                issues.add(new RunIssue(issue.getString("key"), null, issue.has("target") ? issue.getInt("target") : null,
                    Outcome.valueOf(issue.getString("outcome")), text(issue, "message")));
            }
            return new RunJson(targets, issues, report.getLong("hidden"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<JSONObject> objects(JSONArray array) throws JSONException {
        List<JSONObject> objects = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            objects.add(array.getJSONObject(i));
        }
        return objects;
    }

    private static String text(JSONObject json, String name) throws JSONException {
        return json.has(name) ? json.getString(name) : null;
    }
}
