/*
 * The MIT License
 *
 * Copyright (c) 2016, CloudBees, Inc.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package com.cloudbees.jenkins.plugins.bitbucket.impl.webhook.cloud;

import com.cloudbees.jenkins.plugins.bitbucket.BitbucketSCMSource;
import com.cloudbees.jenkins.plugins.bitbucket.BitbucketTagSCMHead;
import com.cloudbees.jenkins.plugins.bitbucket.BranchSCMHead;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketBranch;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketPullRequest;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketPushEvent;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketPushEvent.Reference;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketPushEvent.Target;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketRepository;
import com.cloudbees.jenkins.plugins.bitbucket.api.HasBranchesAndTags;
import com.cloudbees.jenkins.plugins.bitbucket.api.HasPullRequests;
import com.cloudbees.jenkins.plugins.bitbucket.client.BitbucketCloudApiClient;
import com.cloudbees.jenkins.plugins.bitbucket.client.branch.BitbucketCloudBranch;
import edu.umd.cs.findbugs.annotations.NonNull;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.plugins.git.AbstractGitSCMSource;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMRevision;
import jenkins.scm.api.SCMSource;
import org.apache.commons.lang3.Strings;

final class CloudPushEvent extends AbstractSCMHeadEvent<BitbucketPushEvent>
        implements HasPullRequests, HasBranchesAndTags {

    private static final Logger LOGGER = Logger.getLogger(CloudPushEvent.class.getName());

    CloudPushEvent(Type type, BitbucketPushEvent payload, String origin) {
        super(type, payload, origin);
    }

    @NonNull
    @Override
    public String getSourceName() {
        return getRepository().getRepositoryName();
    }

    @NonNull
    @Override
    public Map<SCMHead, SCMRevision> heads(@NonNull SCMSource source) {
        if (!(source instanceof BitbucketSCMSource)) {
            return Collections.emptyMap();
        }
        BitbucketSCMSource src = (BitbucketSCMSource) source;
        if (!isServerURLMatch(src.getServerUrl())) {
            return Collections.emptyMap();
        }
        if (!Strings.CI.equals(src.getRepoOwner(), getPayload().getRepository().getOwnerName())) {
            return Collections.emptyMap();
        }
        if (!src.getRepository().equalsIgnoreCase(getPayload().getRepository().getRepositoryName())) {
            return Collections.emptyMap();
        }

        Map<SCMHead, SCMRevision> result = new HashMap<>();
        for (BitbucketPushEvent.Change change : getPayload().getChanges()) {
            if (change.isClosed()) {
                result.put(new BranchSCMHead(change.getOld().getName()), null);
            } else {
                Reference newChange = change.getNew();
                Target target = newChange.getTarget();

                SCMHead head;
                String eventType = newChange.getType();
                if ("tag".equals(eventType)) {
                    Date tagDate = newChange.getDate() != null ? newChange.getDate() : target.getDate();
                    if (tagDate == null) {
                        tagDate = new Date();
                    }
                    head = new BitbucketTagSCMHead(newChange.getName(), tagDate.getTime());
                } else {
                    head = new BranchSCMHead(newChange.getName());
                }
                result.put(head, new AbstractGitSCMSource.SCMRevisionImpl(head, target.getHash()));
            }
        }
        return result;
    }

    @Override
    public Iterable<BitbucketPullRequest> getPullRequests(BitbucketSCMSource src) throws InterruptedException {
        List<BitbucketPullRequest> result = new ArrayList<>();
        Set<String> seenPrIds = new HashSet<>();

        for (BitbucketPushEvent.Change change : getPayload().getChanges()) {
            Reference ref = change.isClosed() ? change.getOld() : change.getNew();
            if (ref == null || "tag".equals(ref.getType())) {
                continue;
            }
            String branchName = ref.getName();
            try (BitbucketCloudApiClient client = (BitbucketCloudApiClient) src.buildBitbucketClient()) {
                for (BitbucketPullRequest pr : client.getPullRequestsByBranch(branchName)) {
                    if (seenPrIds.add(pr.getId())) {
                        result.add(pr);
                    }
                }
            } catch (IOException e) {
                LOGGER.log(Level.WARNING, "Failed to retrieve pull requests for branch {0} from Bitbucket Cloud", branchName);
                LOGGER.log(Level.WARNING, "Exception details", e);
            }
        }

        return result;
    }

    @Override
    public Iterable<BitbucketBranch> getBranches(BitbucketSCMSource src) throws InterruptedException {
        List<BitbucketBranch> branches = new ArrayList<>();
        for (BitbucketPushEvent.Change change : getPayload().getChanges()) {
            if (change.isClosed()) {
                // Deleted branch — still provide it so the observer can mark it dead.
                // Null revision signals deletion; the name is from the old ref.
                Reference old = change.getOld();
                if (old != null && !"tag".equals(old.getType())) {
                    branches.add(new BitbucketCloudBranch(old.getName(), null, 0));
                }
            } else {
                Reference newChange = change.getNew();
                if (!"tag".equals(newChange.getType())) {
                    Target target = newChange.getTarget();
                    long dateMillis = target.getDate() != null ? target.getDate().getTime() : 0;
                    branches.add(new BitbucketCloudBranch(newChange.getName(), target.getHash(), dateMillis));
                }
            }
        }
        return branches;
    }

    @Override
    public Iterable<BitbucketBranch> getTags(BitbucketSCMSource src) throws InterruptedException {
        List<BitbucketBranch> tags = new ArrayList<>();
        for (BitbucketPushEvent.Change change : getPayload().getChanges()) {
            if (change.isClosed()) {
                Reference old = change.getOld();
                if (old != null && "tag".equals(old.getType())) {
                    tags.add(new BitbucketCloudBranch(old.getName(), null, 0));
                }
            } else {
                Reference newChange = change.getNew();
                if ("tag".equals(newChange.getType())) {
                    Target target = newChange.getTarget();
                    Date tagDate = newChange.getDate() != null ? newChange.getDate() : target.getDate();
                    long dateMillis = tagDate != null ? tagDate.getTime() : 0;
                    tags.add(new BitbucketCloudBranch(newChange.getName(), target.getHash(), dateMillis));
                }
            }
        }
        return tags;
    }

    @Override
    protected BitbucketRepository getRepository() {
        return getPayload().getRepository();
    }
}
