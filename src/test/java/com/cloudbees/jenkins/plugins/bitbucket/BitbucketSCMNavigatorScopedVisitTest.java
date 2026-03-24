/*
 * The MIT License
 *
 * Copyright (c) 2026, CloudBees, Inc.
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
package com.cloudbees.jenkins.plugins.bitbucket;

import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketApi;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketMockApiFactory;
import com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketRequestException;
import com.cloudbees.jenkins.plugins.bitbucket.client.repository.BitbucketCloudRepository;
import com.cloudbees.jenkins.plugins.bitbucket.test.util.BitbucketClientMockUtils;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.TaskListener;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import jenkins.scm.api.SCMHead;
import jenkins.scm.api.SCMHeadEvent;
import jenkins.scm.api.SCMNavigator;
import jenkins.scm.api.SCMRevision;
import jenkins.scm.api.SCMSource;
import jenkins.scm.api.SCMSourceObserver;
import jenkins.scm.api.SCMSourceObserver.ProjectObserver;
import jenkins.scm.api.SCMSourceOwner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests for the scoped {@code visitSources(observer, event)} overrides in
 * {@link BitbucketSCMNavigator} that fetch a single repository by name
 * instead of listing all repositories in the workspace.
 */
@WithJenkins
class BitbucketSCMNavigatorScopedVisitTest {

    private static final String SERVER_URL = "http://bitbucket.test";
    private static final String REPO_OWNER = "myteam";

    @SuppressWarnings("unused")
    private static JenkinsRule rule;

    @BeforeAll
    static void init(JenkinsRule rule) {
        BitbucketSCMNavigatorScopedVisitTest.rule = rule;
    }

    @AfterEach
    void tearDown() {
        BitbucketMockApiFactory.clear();
    }

    /**
     * When a SCMHeadEvent names a valid repository, visitSources should
     * process only that single repo via getRepository() instead of listing all.
     */
    @Test
    void visitSources_withHeadEvent_scopesToSingleRepo() throws Exception {
        BitbucketApi api = createMockApiWithSingleRepo("repo1");
        BitbucketMockApiFactory.add(SERVER_URL, api);

        BitbucketSCMNavigator navigator = createNavigator();
        SCMHeadEvent<?> event = createHeadEvent("repo1");
        TestObserver observer = new TestObserver();

        navigator.visitSources(observer, event);

        assertThat(observer.getObserved())
                .as("Should observe only the single repo named in the event")
                .containsExactly("repo1");
    }

    /**
     * When getRepository() throws a 404 BitbucketRequestException,
     * visitSingleSource returns false and the caller falls back to the
     * default full-scan visitSources(observer). The full scan uses a
     * name filter matching the event source name, so "nonexistent-repo"
     * won't match any mock repos — the observer sees nothing. The key
     * assertion is that no exception propagates (the 404 is caught).
     */
    @Test
    void visitSources_withHeadEvent_fallsBackOn404() throws Exception {
        BitbucketApi api = createMockApiWithRepoNotFound();
        BitbucketMockApiFactory.add(SERVER_URL, api);

        BitbucketSCMNavigator navigator = createNavigator();
        SCMHeadEvent<?> event = createHeadEvent("nonexistent-repo");
        TestObserver observer = new TestObserver();

        // Should not throw — 404 is caught, fallback runs
        navigator.visitSources(observer, event);

        // The scoped path failed (404), so "nonexistent-repo" was NOT observed
        // via the single-repo path. The fallback full-scan runs but the name
        // filter won't match any mock repos either.
        assertThat(observer.getObserved())
                .as("Scoped lookup failed with 404; fallback ran without error")
                .doesNotContain("nonexistent-repo");
    }

    /**
     * When getRepository() throws a generic IOException,
     * visitSingleSource returns false and falls back to full scan.
     * Same as the 404 case — no exception should propagate.
     */
    @Test
    void visitSources_withHeadEvent_fallsBackOnIOException() throws Exception {
        BitbucketApi api = createMockApiWithRepoIOException();
        BitbucketMockApiFactory.add(SERVER_URL, api);

        BitbucketSCMNavigator navigator = createNavigator();
        SCMHeadEvent<?> event = createHeadEvent("broken-repo");
        TestObserver observer = new TestObserver();

        // Should not throw — IOException is caught, fallback runs
        navigator.visitSources(observer, event);

        assertThat(observer.getObserved())
                .as("Scoped lookup failed with IOException; fallback ran without error")
                .doesNotContain("broken-repo");
    }

    /**
     * When the event source name is blank, visitSingleSource returns
     * false immediately and falls back to full scan.
     */
    @Test
    void visitSources_withBlankSourceName_fallsBackToFullScan() throws Exception {
        BitbucketApi api = BitbucketClientMockUtils.getAPIClientMock(false, false);
        BitbucketMockApiFactory.add(SERVER_URL, api);

        BitbucketSCMNavigator navigator = createNavigator();
        SCMHeadEvent<?> event = createHeadEvent("");
        TestObserver observer = new TestObserver();

        // Should not throw — blank name triggers immediate fallback
        navigator.visitSources(observer, event);

        // The full scan runs via the default super.visitSources(observer, event)
        // which applies a name filter for "" — no repos match an empty name
        assertThat(observer.getObserved())
                .as("Blank source name triggers fallback without error")
                .isEmpty();
    }

    // --- helpers ---

    private BitbucketSCMNavigator createNavigator() {
        BitbucketSCMNavigator navigator = new BitbucketSCMNavigator(REPO_OWNER);
        navigator.setServerUrl(SERVER_URL);
        navigator.setTraits(Collections.emptyList());
        return navigator;
    }

    private BitbucketApi createMockApiWithSingleRepo(String repoName) throws Exception {
        BitbucketApi api = BitbucketClientMockUtils.getAPIClientMock(false, false);

        BitbucketCloudRepository repo = new BitbucketCloudRepository();
        repo.setFullName(REPO_OWNER + "/" + repoName);
        HashMap<String, List<com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketHref>> links = new HashMap<>();
        links.put("clone", List.of(
                new com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketHref("http",
                        "https://bitbucket.org/" + REPO_OWNER + "/" + repoName + ".git"),
                new com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketHref("ssh",
                        "ssh://git@bitbucket.org/" + REPO_OWNER + "/" + repoName + ".git")
        ));
        links.put("self", List.of(
                new com.cloudbees.jenkins.plugins.bitbucket.api.BitbucketHref(
                        "https://api.bitbucket.org/2.0/repositories/" + REPO_OWNER + "/" + repoName)
        ));
        repo.setLinks(links);
        when(api.getRepository()).thenReturn(repo);

        return api;
    }

    private BitbucketApi createMockApiWithRepoNotFound() throws Exception {
        BitbucketApi api = BitbucketClientMockUtils.getAPIClientMock(false, false);
        when(api.getRepository()).thenThrow(new BitbucketRequestException(404, "Not Found"));
        return api;
    }

    private BitbucketApi createMockApiWithRepoIOException() throws Exception {
        BitbucketApi api = BitbucketClientMockUtils.getAPIClientMock(false, false);
        when(api.getRepository()).thenThrow(new IOException("Connection refused"));
        return api;
    }

    private SCMHeadEvent<?> createHeadEvent(String sourceName) {
        return new StubSCMHeadEvent(sourceName);
    }

    /**
     * Minimal SCMHeadEvent stub that provides a source name for the
     * visitSources(observer, event) override to extract.
     */
    private static class StubSCMHeadEvent extends SCMHeadEvent<String> {
        private final String sourceName;

        StubSCMHeadEvent(String sourceName) {
            super(Type.UPDATED, sourceName, null);
            this.sourceName = sourceName;
        }

        @Override
        public boolean isMatch(@NonNull SCMNavigator navigator) {
            return navigator instanceof BitbucketSCMNavigator;
        }

        @NonNull
        @Override
        public String getSourceName() {
            return sourceName;
        }

        @Override
        public boolean isMatch(@NonNull SCMSource source) {
            return false;
        }

        @NonNull
        @Override
        public Map<SCMHead, SCMRevision> heads(@NonNull SCMSource source) {
            return Collections.emptyMap();
        }

        @Override
        public boolean isMatch(@NonNull hudson.scm.SCM scm) {
            return false;
        }
    }

    /**
     * Simple observer that records which repository names were observed.
     * Reuses the same pattern as {@code SCMNavigatorTest.SCMSourceObserverImpl}.
     */
    private static class TestObserver extends SCMSourceObserver {
        private final List<String> observed = new ArrayList<>();
        private final SCMSourceOwner owner;
        private final TaskListener listener;

        TestObserver() {
            this.owner = mock(SCMSourceOwner.class);
            when(owner.getSCMSources()).thenReturn(Collections.emptyList());
            this.listener = BitbucketClientMockUtils.getTaskListenerMock();
        }

        @NonNull
        @Override
        public SCMSourceOwner getContext() {
            return owner;
        }

        @NonNull
        @Override
        public TaskListener getListener() {
            return listener;
        }

        @NonNull
        @Override
        public ProjectObserver observe(@NonNull String projectName) {
            observed.add(projectName);
            return new ProjectObserver() {
                @Override
                public void addSource(@NonNull SCMSource source) {}

                @Override
                public void addAttribute(@NonNull String key, Object value) {}

                @Override
                public void complete() {}
            };
        }

        @Override
        public void addAttribute(@NonNull String key, Object value) {}

        List<String> getObserved() {
            return observed;
        }
    }
}
