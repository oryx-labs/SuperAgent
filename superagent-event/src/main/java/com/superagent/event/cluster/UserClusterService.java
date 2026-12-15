package com.superagent.event.cluster;

import com.superagent.api.inbox.EventClusterDto;
import com.superagent.api.inbox.EventDecisionDto;
import com.superagent.core.inbox.EventCluster;
import com.superagent.core.inbox.EventClusterStore;
import com.superagent.core.inbox.EventDecision;
import com.superagent.core.inbox.EventDecisionStore;
import com.superagent.core.inbox.EventLinkStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/** The owner's side of clusters: what arrived, what it is made of, and the moves a person can make on it. */
@Service
public class UserClusterService {

    private static final int RECENT = 500;

    private final EventClusterStore clusters;
    private final EventDecisionStore decisions;
    private final EventLinkStore links;
    private final ClusterFeedbackService feedback;
    /** Who belongs to which project; null in tests, where the project views are unavailable. */
    private com.superagent.core.project.ProjectAccess projects;

    public UserClusterService(EventClusterStore clusters, EventDecisionStore decisions, EventLinkStore links,
                              ClusterFeedbackService feedback) {
        this.clusters = clusters;
        this.decisions = decisions;
        this.links = links;
        this.feedback = feedback;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProjects(com.superagent.core.project.ProjectAccess projects) {
        this.projects = projects;
    }

    /** The owner's clusters, newest activity first; {@code state} blank means all. */
    public List<EventClusterDto> list(String owner, String state, int limit) {
        String wanted = state == null ? "" : state.strip().toUpperCase(Locale.ROOT);
        return clusters.byOwner(owner, Math.max(1, Math.min(limit, RECENT))).stream()
                .filter(c -> wanted.isEmpty() || c.state().name().equals(wanted))
                .map(this::toDto).toList();
    }

    public EventClusterDto get(String owner, String id) {
        return toDto(feedback.require(owner, id));
    }

    /** What the pipeline decided about this cluster, oldest first. */
    public List<EventDecisionDto> decisions(String owner, String id) {
        EventCluster cluster = feedback.require(owner, id);
        return decisions.byCluster(cluster.id(), 200).stream().map(UserClusterService::toDto).toList();
    }

    /** The message ids the cluster is made of, oldest first. */
    public List<String> messages(String owner, String id) {
        return links.targets(feedback.require(owner, id).id(), "message");
    }

    public EventClusterDto noise(String owner, String id, String why) {
        return toDto(feedback.markNoise(owner, id, why));
    }

    public EventClusterDto reopen(String owner, String id, String why) {
        return toDto(feedback.reopen(owner, id, why));
    }

    public EventClusterDto done(String owner, String id, String why) {
        return toDto(feedback.markDone(owner, id, why));
    }

    public EventClusterDto snooze(String owner, String id, int minutes) {
        return toDto(feedback.snooze(owner, id, java.time.Duration.ofMinutes(Math.max(1, minutes))));
    }

    public EventClusterDto merge(String owner, String id, String intoId) {
        return toDto(feedback.merge(owner, id, intoId));
    }

    public EventClusterDto split(String owner, String id, List<String> messageIds) {
        return toDto(feedback.split(owner, id, messageIds));
    }

    private EventClusterDto toDto(EventCluster c) {
        return new EventClusterDto(c.id(), c.title(), c.summary(), c.scope(), c.projectId(), c.state().name(),
                c.lastMessageId(), c.lastActivityAt(), c.createdAt(), links.targets(c.id(), "message").size());
    }

    // --- a project's events, for its members ---

    public List<EventClusterDto> projectList(String user, String projectId, String state, int limit) {
        requireMember(user, projectId);
        String wanted = state == null ? "" : state.strip().toUpperCase(java.util.Locale.ROOT);
        return clusters.byProject(projectId, Math.max(1, Math.min(limit, RECENT))).stream()
                .filter(c -> wanted.isEmpty() || c.state().name().equals(wanted))
                .map(this::toDto).toList();
    }

    public EventClusterDto projectGet(String user, String projectId, String id) {
        requireMember(user, projectId);
        return toDto(feedback.requireProject(projectId, id));
    }

    public List<EventDecisionDto> projectDecisions(String user, String projectId, String id) {
        requireMember(user, projectId);
        return decisions.byCluster(feedback.requireProject(projectId, id).id(), 200).stream()
                .map(UserClusterService::toDto).toList();
    }

    public EventClusterDto projectNoise(String user, String projectId, String id, String why) {
        requireMember(user, projectId);
        return toDto(feedback.markNoiseInProject(projectId, id, why));
    }

    public EventClusterDto projectReopen(String user, String projectId, String id, String why) {
        requireMember(user, projectId);
        return toDto(feedback.reopenInProject(projectId, id, why));
    }

    public EventClusterDto projectDone(String user, String projectId, String id, String why) {
        requireMember(user, projectId);
        return toDto(feedback.doneInProject(projectId, id, why));
    }

    public EventClusterDto projectSnooze(String user, String projectId, String id, int minutes) {
        requireMember(user, projectId);
        return toDto(feedback.snoozeInProject(projectId, id, java.time.Duration.ofMinutes(Math.max(1, minutes))));
    }

    private void requireMember(String user, String projectId) {
        if (projects == null) {
            throw new IllegalStateException("项目功能不可用");
        }
        if (!projects.member(projectId, user)) {
            throw new com.superagent.core.error.ForbiddenException("你不在这个项目里");
        }
    }

    private static EventDecisionDto toDto(EventDecision d) {
        return new EventDecisionDto(d.id(), d.clusterId(), d.stage(), d.action(), d.confidence(), d.reason(), d.by(),
                d.createdAt());
    }
}
