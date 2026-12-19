package com.alcovia.tools.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Roadmap(String student_id, String updated_at, List<Goal> goals) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Goal(String goal_id, String title, List<Milestone> milestones) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Milestone(String milestone_id, String title, String status, String due_date) {
    }
}
