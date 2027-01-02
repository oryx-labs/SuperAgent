package com.superagent.plugin.coding;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.superagent.plugin.api.HarnessState;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A coding task's record besides what every flow keeps: the repository and branch, the spec, each check and review round. */
@JsonAutoDetect(fieldVisibility = JsonAutoDetect.Visibility.ANY, getterVisibility = JsonAutoDetect.Visibility.NONE,
        isGetterVisibility = JsonAutoDetect.Visibility.NONE)
@JsonIgnoreProperties(ignoreUnknown = true)
public class CodingState extends HarnessState {

    public record ChangedFile(String path, int added, int removed) {
    }

    public record Check(String command, int exitCode, long millis, String logTail) {
    }

    public record Round(int round, Instant at, boolean passed, List<Check> checks, String fix) {
    }

    /**
     * One go at a conflicted rebase: the developer resolved {@code commit}'s conflicts in {@code files} (or fixed what the
     * checks found after), and the platform judged it: no markers, the rebase went on, the verify commands, a review of
     * just the resolution. {@code reason}: why it didn't pass.
     */
    public record ConflictRound(int round, Instant at, String model, String commit, List<String> files, String summary,
                                List<PlatformCheck> checks, String verdict, boolean passed, String reason) {
    }

    /** A small change: one or two files; the spec step is skipped, the plan is written inside the develop step. */
    public boolean small;
    /** The largest context one request of the last develop turn read; a long conversation is replaced before the next turn. */
    public long developContext;
    public String mode;          // local | remote
    public String repo;          // the path or URL as given
    public String machine;       // the Worker it's done on (its repository, worktree, git); null: this server
    public String machineName;   // that Worker's name, for the page; null: this server, or recorded before names were
    public String workRoot;      // where its worktree goes on that machine (text naming it); null: not placed yet
    public List<String> codeRoots = new ArrayList<>(); // the code directories allowed on that machine
    public String baseBranch;
    public String baseSha;
    public String branch;        // agent/<task>
    public boolean pushed;       // a remote one's branch is on the remote: another machine can carry on from it
    /** The clone of a remote one that finished (its directory): a {@code .git} anywhere else is a failed one's. */
    public String cloned;
    public String delivery;      // merge | pr
    /** The repository asks a person to merge: delivery stops until the platform says it may go on. */
    public boolean humanMerge;
    /** The branch this delivery merges into; null: baseBranch. The user may name another one at the delivery stop. */
    public String deliveryTarget;
    /** The commit the person was asked to approve, and the branch it goes into: an approval binds to it (M3). */
    public String mergeAskSha;
    public String mergeAskTarget;

    /** Where delivery lands: the branch the user named at the stop, else the one the task started on. */
    public String deliveryBranch() {
        return deliveryTarget == null || deliveryTarget.isBlank() ? baseBranch : deliveryTarget;
    }
    /** Requirement supplied by the user when an older task had no brief. */
    public String supplementedBrief;
    /** The conversation the spec is written in on the planner model: retries and revisions continue it. */
    public String specConversation;
    public String spec;
    public boolean specApproved;
    /** The agent's answer to the user's message: the waiting step goes on, with {@link #flowHint} when it gave one. */
    public boolean flowGo;
    public String flowHint;
    public List<String> verifyCommands = new ArrayList<>();
    public List<ChangedFile> files = new ArrayList<>();
    /** The base {@link #files} was last read against; when the base moves forward (a rebase), the list keeps what the task changed before. */
    public String changesBase;
    /** The base moved forward while the task ran: {@link #files} is the task's own change, not only what still differs from the base. */
    public boolean changesRebased;
    /**
     * What the verify commands left in the worktree that git doesn't ignore (build output, caches such as
     * {@code __pycache__/}): not the task's work, so never committed. A directory ends with {@code /}.
     */
    public List<String> generated = new ArrayList<>();
    /** Uncommitted files in the user's checkout when the task started: what a merge may collide with. */
    public List<String> dirtyAtStart = new ArrayList<>();
    /** Each file's diff: too big for the state JSON, kept beside it and fetched when a file is opened. */
    public transient Map<String, String> patches = new LinkedHashMap<>();
    public List<Round> rounds = new ArrayList<>();
    public int fixBudget = 3;
    /** The person said to go on at a verification failure in a module the change can't affect: it may be fixed too. */
    public boolean fixUnrelated;
    /** Times the spec step was entered without a usable spec; past the cap the platform stops rewriting it. */
    public int specEntries;
    public int reviewRounds;
    /** HEAD when the last review sent work back: the next review only looks at what changed since (null: the whole change). */
    public String reviewedSha;
    public int loopRound;
    /** Where the stop rules start counting (a reply from the user after a stop starts them over). */
    public int loopBase;
    public double spendBase;
    public int nextFindingId = 1;
    public List<String> waived = new ArrayList<>();
    /** The blocking review issues a person had it delivered with, unfixed (0: none). */
    public int openIssuesAtDelivery;
    /** The last fix round stopped on a spec clash and changed nothing: the answer goes straight to the next fix round. */
    public boolean specClash;
    /** What the person decided about spec clashes: the review judges by it where it differs from the criteria. */
    public String specRuling;
    /** The pull / merge request delivered and still followed (null: none, or no longer followed). */
    public String prUrl;
    /** The connector whose token looks it up. */
    public String prConnector;
    public Instant prOpenedAt;
    /** Fix rounds run for what came back on the request, and where the budget starts counting ("继续" moves it). */
    public int prRounds;
    public int prRoundsBase;
    /** The head commit whose CI failure / conflict was already handed to a fix round. */
    public String prSeenFailure;
    public String prSeenConflict;
    /** Notes up to this time were already handed to a fix round. */
    public Instant prSeenNotes;
    /** When the request was last looked up successfully, and whether the owner was told it could not be. */
    public Instant prReachedAt;
    public boolean prUnreachableTold;
    /** A fix round for the request is under way: it ends in a delivery (push), not in looking at the request. */
    public boolean prFixing;
    /** The developer's case against issues of the last round, for the next review to rule on. */
    public List<Rebuttal> pendingRebuttals = new ArrayList<>();
    /** The developer's hand-over note, as the reviewer reads it. */
    public String handoff;
    /** Resolving a conflicted rebase before delivery: the commit it is rebasing onto while under way, each go at it. */
    public String rebaseOnto;
    /** The task's branch and base before the resolve step rebased it, to go back to if it gives up (null otherwise). */
    public String preRebaseHead;
    public String preRebaseBase;
    /** How often delivery went back to resolving since the user last said go on. */
    public int resolveTimes;
    public List<ConflictRound> conflicts = new ArrayList<>();
    /** What the user said about the conflicts ("以 main 为准"…), for every go at resolving them until delivery. */
    public String conflictHint;
    /** A platform step that failed after the model's turn was done (the commit): a retry redoes only that. */
    public String platformPending;
    /** The conflict commit the last resolve prompt was about: a later round on it gets a short prompt. */
    public String resolveCommit;
    /** The review round that was asked again after an answer with no verdict (0: none). */
    public int reviewRetry;
    /** The verification that passed, by the tree it ran on: the same content is not verified twice. */
    public String verifiedTree;
    public List<String> verifiedCommands;
    public String verifiedWorkspace;
    public Round verifiedRound;
    /**
     * Where verification failures are fixed: a conversation of its own, not the developer's. That one carries the whole
     * develop step (well over 100k tokens), and every request of a fix round would read it all again.
     */
    public String fixConversation;
    public boolean fixConversationStarted;
    /** The review that passed, by the tree it looked at. */
    public String reviewedTree;
    public String reviewedVerdict;

    /** Delivered as a pull / merge request that is still followed for what comes back on it. */
    public boolean following() {
        return prUrl != null;
    }

    public static CodingState fromJson(String json) {
        return HarnessState.fromJson(json, CodingState.class);
    }
}
