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
package com.cloudbees.jenkins.plugins.bitbucket.api;

import com.cloudbees.jenkins.plugins.bitbucket.BitbucketSCMSource;

/**
 * Marker interface for {@link jenkins.scm.api.SCMHeadEvent} implementations that can
 * provide the specific branches and tags affected by the event, avoiding the need to
 * fetch all branches/tags from the remote API during {@code source.fetch()}.
 *
 * @since TODO
 * @see HasPullRequests
 */
public interface HasBranchesAndTags {

    /**
     * Returns the branches affected by this event.
     * Implementations should return only the branches that were created, updated, or deleted.
     *
     * @param src the SCM source
     * @return the affected branches, or an empty iterable if no branches are affected
     * @throws InterruptedException if interrupted
     */
    Iterable<BitbucketBranch> getBranches(BitbucketSCMSource src) throws InterruptedException;

    /**
     * Returns the tags affected by this event.
     * Implementations should return only the tags that were created, updated, or deleted.
     *
     * @param src the SCM source
     * @return the affected tags, or an empty iterable if no tags are affected
     * @throws InterruptedException if interrupted
     */
    Iterable<BitbucketBranch> getTags(BitbucketSCMSource src) throws InterruptedException;
}
