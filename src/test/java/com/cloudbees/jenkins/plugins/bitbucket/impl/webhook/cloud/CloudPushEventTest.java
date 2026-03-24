/*
 * The MIT License
 *
 * Copyright (c) 2025, CloudBees, Inc.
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
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketBranch;
import com.cloudbees.jenkins.plugins.bitbucket.api.HasBranchesAndTags;
import com.cloudbees.jenkins.plugins.bitbucket.api.HasPullRequests;
import com.cloudbees.jenkins.plugins.bitbucket.api.endpoint.BitbucketEndpoint;
import com.cloudbees.jenkins.plugins.bitbucket.hooks.HookEventType;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import jenkins.scm.api.SCMEvent.Type;
import jenkins.scm.api.SCMHeadEvent;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link CloudPushEvent} — specifically the {@link HasBranchesAndTags}
 * and {@link HasPullRequests} interface implementations added in Phase 1.
 */
class CloudPushEventTest {

    private CloudPushWebhookProcessor processor;
    private CloudPushEvent capturedEvent;

    @BeforeEach
    void setup() {
        processor = new CloudPushWebhookProcessor() {
            @Override
            public void notifyEvent(SCMHeadEvent<?> event, int delaySeconds) {
                CloudPushEventTest.this.capturedEvent = (CloudPushEvent) event;
            }
        };
    }

    @Test
    void implementsHasBranchesAndTags() throws Exception {
        processPayload("commit_created.json");
        assertThat(capturedEvent).isInstanceOf(HasBranchesAndTags.class);
    }

    @Test
    void implementsHasPullRequests() throws Exception {
        processPayload("commit_created.json");
        assertThat(capturedEvent).isInstanceOf(HasPullRequests.class);
    }

    @Test
    void getBranches_extractsBranchFromPush() throws Exception {
        processPayload("commit_created.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> branches = toList(capturedEvent.getBranches(src));

        assertThat(branches).hasSize(1);
        assertThat(branches.get(0).getName()).isEqualTo("feature/issue-819");
        assertThat(branches.get(0).getRawNode()).isNotNull();
    }

    @Test
    void getBranches_skipsTagChanges() throws Exception {
        processPayload("tag_created.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> branches = toList(capturedEvent.getBranches(src));

        // Tag-only push should produce no branches
        assertThat(branches).isEmpty();
    }

    @Test
    void getTags_extractsTagFromPush() throws Exception {
        processPayload("tag_created.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> tags = toList(capturedEvent.getTags(src));

        assertThat(tags).hasSize(1);
        assertThat(tags.get(0).getName()).isEqualTo("simple-tag");
        assertThat(tags.get(0).getRawNode()).isNotNull();
    }

    @Test
    void getTags_skipsBranchChanges() throws Exception {
        processPayload("commit_created.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> tags = toList(capturedEvent.getTags(src));

        // Branch-only push should produce no tags
        assertThat(tags).isEmpty();
    }

    @Test
    void getBranches_mixedPayload_returnsBranchesOnly() throws Exception {
        processPayload("mixed_branch_and_tag.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> branches = toList(capturedEvent.getBranches(src));

        assertThat(branches).hasSize(1);
        assertThat(branches.get(0).getName()).isEqualTo("feature/mixed");
    }

    @Test
    void getTags_mixedPayload_returnsTagsOnly() throws Exception {
        processPayload("mixed_branch_and_tag.json");
        assertThat(capturedEvent).isNotNull();

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> tags = toList(capturedEvent.getTags(src));

        assertThat(tags).hasSize(1);
        assertThat(tags.get(0).getName()).isEqualTo("v1.0.0");
    }

    @Test
    void getBranches_deletedBranch_returnsWithNullHash() throws Exception {
        processPayload("branch_deleted.json");
        assertThat(capturedEvent).isNotNull();
        assertThat(capturedEvent.getType()).isEqualTo(Type.REMOVED);

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> branches = toList(capturedEvent.getBranches(src));

        assertThat(branches).hasSize(1);
        assertThat(branches.get(0).getName()).isEqualTo("feature/old-branch");
        assertThat(branches.get(0).getRawNode()).isNull();
    }

    @Test
    void getTags_deletedTag_returnsWithNullHash() throws Exception {
        processPayload("tag_deleted.json");
        assertThat(capturedEvent).isNotNull();
        assertThat(capturedEvent.getType()).isEqualTo(Type.REMOVED);

        BitbucketSCMSource src = new BitbucketSCMSource("AMUNIZ", "test-repos");
        List<BitbucketBranch> tags = toList(capturedEvent.getTags(src));

        assertThat(tags).hasSize(1);
        assertThat(tags.get(0).getName()).isEqualTo("v0.9.0");
        assertThat(tags.get(0).getRawNode()).isNull();
    }

    private void processPayload(String resource) throws IOException {
        processor.process(HookEventType.PUSH.getKey(), loadResource(resource),
                Collections.emptyMap(), mock(BitbucketEndpoint.class));
    }

    private String loadResource(String resource) throws IOException {
        try (InputStream stream = this.getClass().getResourceAsStream(resource)) {
            assertThat(stream).as("Test resource %s not found", resource).isNotNull();
            return IOUtils.toString(stream, StandardCharsets.UTF_8);
        }
    }

    private static <T> List<T> toList(Iterable<T> iterable) {
        List<T> list = new ArrayList<>();
        iterable.forEach(list::add);
        return list;
    }
}
