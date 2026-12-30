package com.garfieldarlene.jira.nextstop.plan;

import com.atlassian.jira.util.json.JSONArray;
import com.atlassian.jira.util.json.JSONException;
import com.atlassian.jira.util.json.JSONObject;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;

import java.util.ArrayList;
import java.util.List;

/** The form in which plans are stored. */
final class PlanJson {

    private PlanJson() {
    }

    static String write(List<Move> moves, Destination rest) {
        try {
            JSONArray array = new JSONArray();
            for (Move move : moves) {
                array.put(new JSONObject().put("to", write(move.destination())).put("issues", new JSONArray(move.issueKeys())));
            }
            return new JSONObject().put("moves", array).put("rest", write(rest)).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static List<Move> moves(String json) {
        try {
            JSONArray array = new JSONObject(json).getJSONArray("moves");
            List<Move> moves = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONArray issues = array.getJSONObject(i).getJSONArray("issues");
                List<String> keys = new ArrayList<>();
                for (int j = 0; j < issues.length(); j++) {
                    keys.add(issues.getString(j));
                }
                moves.add(new Move(destination(array.getJSONObject(i).getJSONObject("to")), keys));
            }
            return moves;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static Destination rest(String json) {
        try {
            return destination(new JSONObject(json).getJSONObject("rest"));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject write(Destination destination) throws JSONException {
        // Leaves out what is null.
        return new JSONObject().put("kind", destination.kind().name())
            .putOpt("board", destination.boardId()).putOpt("sprint", destination.sprintId());
    }

    private static Destination destination(JSONObject json) throws JSONException {
        return new Destination(Destination.Kind.valueOf(json.getString("kind")),
            json.has("board") ? json.getLong("board") : null, json.has("sprint") ? json.getLong("sprint") : null);
    }
}
