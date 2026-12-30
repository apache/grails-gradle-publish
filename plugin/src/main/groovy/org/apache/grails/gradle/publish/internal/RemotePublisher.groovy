/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 */
package org.apache.grails.gradle.publish.internal

import groovy.transform.CompileStatic
import org.apache.grails.gradle.publish.PublishType
import org.apache.grails.gradle.publish.internal.http.HttpCredentials
import org.apache.grails.gradle.publish.internal.http.HttpTransport
import org.apache.grails.gradle.publish.internal.remote.CentralDeployment
import org.apache.grails.gradle.publish.internal.remote.CentralPortalClient
import org.apache.grails.gradle.publish.internal.remote.Nexus3Client
import org.apache.grails.gradle.publish.internal.remote.NexusStagingClient
import org.apache.grails.gradle.publish.internal.remote.StagingRepository
import org.apache.grails.gradle.publish.internal.upload.CentralBundle
import org.apache.grails.gradle.publish.internal.upload.CentralRequirements
import org.apache.grails.gradle.publish.internal.upload.FileRepositoryAccess
import org.apache.grails.gradle.publish.internal.upload.HttpRepositoryAccess
import org.apache.grails.gradle.publish.internal.upload.MavenMetadataMerger
import org.apache.grails.gradle.publish.internal.upload.ParallelUploader
import org.apache.grails.gradle.publish.internal.upload.PublishState
import org.apache.grails.gradle.publish.internal.upload.RepositoryAccess
import org.apache.grails.gradle.publish.internal.upload.StagedFile
import org.apache.grails.gradle.publish.internal.upload.StagedRepository
import org.apache.grails.gradle.publish.internal.upload.UploadManifest
import org.gradle.api.InvalidUserDataException
import org.gradle.api.logging.Logger
import org.gradle.api.logging.Logging

import java.nio.file.Files
import java.nio.file.Path

/**
 * The remote side of publishing: uploads what the projects of a build staged, and releases, drops or reports on a
 * release that was uploaded before. Independent of Gradle's project model, so it can be run and tested on its own.
 */
@CompileStatic
class RemotePublisher implements Closeable {

    private static final Logger LOG = Logging.getLogger(RemotePublisher)

    /** Never uploaded to plain Maven repositories, as before: md5 and sha1 are what Maven clients verify */
    private static final List<String> SHA2 = ['sha256', 'sha512'].asImmutable()

    private final RemoteConfiguration configuration
    private final HttpTransport transport

    RemotePublisher(RemoteConfiguration configuration) {
        this.configuration = configuration
        this.transport = new HttpTransport(configuration.http)
    }

    @Override
    void close() {
        transport.close()
    }

    /**
     * Uploads everything staged in the directories to the repository the build is configured for.
     *
     * Snapshots, and releases to a plain Maven repository, are complete once uploaded. A release to Nexus staging or
     * Maven Central is left closed, or validated, but not released: see {@link #release} and {@link #drop}.
     */
    void upload(Collection<File> stagedDirectories) {
        // first of all: whatever happens to this upload, a later releasePublications must not act on an earlier one
        forgetRecordedRelease()
        StagedRepository staged = StagedRepository.scan(stagedDirectories)
        if ((staged.empty || !staged.modules) && stagedDirectories.any { File directory -> new File(directory, StagedRepository.NOT_PUBLISHED_MARKER).file }) {
            LOG.lifecycle('Nothing is uploaded: no project that is published staged anything (grailsPublish.enabled is false).')
            return
        }
        if (staged.empty || !staged.modules) {
            throw new InvalidUserDataException('Nothing is staged for upload. Run the `stagePublications` task of the projects to publish ' +
                    '(the `publish` task does), and check that the Grails Publish plugin is applied to them.')
        }
        List<StagedFile> emptyJars = staged.emptySourcesAndJavadocJars
        if (emptyJars) {
            throw new InvalidUserDataException("Nothing is uploaded: ${emptyJars.size() == 1 ? 'this jar has' : 'these jars have'} nothing in ${emptyJars.size() == 1 ? 'it' : 'them'}:\n" +
                    emptyJars.collect { StagedFile file -> "  ${file.path}" }.join('\n') + '\n' +
                    'A project is published with its sources and its documentation. Check that the project has sources, and that its ' +
                    'groovydoc or javadoc task is enabled and produces documentation.')
        }
        boolean release = isRelease(staged)
        PublishType type = release ? configuration.releasePublishType : configuration.snapshotPublishType
        LOG.lifecycle('Publishing {} module{} as a {} with {}', staged.modules.size(), staged.modules.size() == 1 ? '' : 's',
                release ? 'release' : 'snapshot', type)
        switch (type) {
            case PublishType.MAVEN_PUBLISH:
                uploadToRepository(staged, require(configuration.mavenUrl, 'MAVEN_PUBLISH_URL', 'mavenPublishUrl', type),
                        optionalBasic(configuration.mavenUsername, configuration.mavenPassword), SHA2)
                break
            case PublishType.NEXUS_PUBLISH:
                if (release) {
                    uploadToNexusStaging(staged)
                } else {
                    uploadToRepository(staged, require(configuration.nexusSnapshotUrl, 'NEXUS_PUBLISH_SNAPSHOT_URL', 'nexusPublishSnapshotUrl', type),
                            nexusCredentials(), nexusSkippedChecksums())
                }
                break
            case PublishType.NEXUS3_PUBLISH:
                if (release) {
                    uploadToNexus3Staging(staged)
                } else {
                    Nexus3Client nexus3 = nexus3Client(nexus3Url())
                    uploadToRepository(staged, nexus3.repositoryUrl(require(configuration.nexus3SnapshotRepository,
                            'NEXUS3_PUBLISH_SNAPSHOT_REPOSITORY', 'nexus3PublishSnapshotRepository', type)), nexus3Credentials(), SHA2)
                }
                break
            case PublishType.CENTRAL_PUBLISH:
                if (release) {
                    uploadToCentral(staged)
                } else {
                    uploadToRepository(staged, require(configuration.centralSnapshotUrl, 'CENTRAL_PUBLISH_SNAPSHOT_URL', 'centralPublishSnapshotUrl', type),
                            HttpCredentials.basic(requireCentralUsername(), requireCentralPassword()), [])
                }
                break
            default:
                throw new InvalidUserDataException("Unsupported publish type ${type}")
        }
    }

    /** Whether the staged modules are published as a release: GRAILS_PUBLISH_RELEASE if set, else their versions */
    private boolean isRelease(StagedRepository staged) {
        if (configuration.release != null) {
            return configuration.release
        }
        if (staged.allSnapshots) {
            return false
        }
        if (staged.allReleases) {
            return true
        }
        throw new InvalidUserDataException('The staged modules mix snapshot and release versions, which cannot be published together: ' +
                "${staged.modules.join(', ')}. Publish them separately, or set GRAILS_PUBLISH_RELEASE to treat all of them alike.")
    }

    // ---------------------------------------------------------------- plain Maven repositories

    private void uploadToRepository(StagedRepository staged, String url, HttpCredentials credentials, Collection<String> skippedChecksums) {
        RepositoryAccess repository = repositoryAccess(url, credentials)
        LOG.lifecycle('Uploading to the Maven repository {}', repository.describe())
        List<StagedFile> files = MavenMetadataMerger.merge(staged.filesWithout(skippedChecksums), repository, configuration.parallelism)
        new ParallelUploader(repository, configuration.parallelism).upload(files)
    }

    /**
     * The record of an earlier uploaded release must not outlive the start of another upload: `publish
     * releasePublications` would otherwise, if this upload is complete once done or fails before it has a record of
     * its own, release that earlier one. Only a Nexus staging repository whose upload did not complete is kept, to be
     * continued; in that state it cannot be released.
     */
    private void forgetRecordedRelease() {
        PublishState recorded = configuration.stateFile != null ? PublishState.read(configuration.stateFile) : null
        if (recorded == null || (recorded.type == PublishState.NEXUS && recorded.phase == PublishState.UPLOADING)) {
            return
        }
        if (recorded.phase != PublishState.RELEASED) {
            LOG.lifecycle('A new upload starts, so the record of the earlier uploaded release {} ({}) is discarded. ' +
                    'To release or drop that one, name it with GRAILS_PUBLISH_DEPLOYMENT_ID.', recorded.id, recorded.phase)
        }
        Files.deleteIfExists(configuration.stateFile)
    }

    private RepositoryAccess repositoryAccess(String url, HttpCredentials credentials) {
        Path directory = localDirectory(url)
        if (directory != null) {
            return new FileRepositoryAccess(directory)
        }
        URI uri = toUri(url)
        requireSecure(uri)
        new HttpRepositoryAccess(transport, url, credentials)
    }

    // ---------------------------------------------------------------- Nexus staging

    private void uploadToNexusStaging(StagedRepository staged) {
        String url = require(configuration.nexusUrl, 'NEXUS_PUBLISH_URL', 'nexusPublishUrl', PublishType.NEXUS_PUBLISH)
        requireSecure(toUri(url))
        NexusStagingClient nexus = new NexusStagingClient(transport, url, nexusCredentials())
        String description = configuration.nexusDescription ?: defaultDescription(staged)

        PublishState state = resumable(nexus, url, description)
        if (state != null) {
            LOG.lifecycle('Continuing the upload into the Nexus staging repository {} that did not complete before', state.id)
        } else {
            String profileId = configuration.nexusStagingProfileId ?: nexus.findProfile(staged.groupIds).id
            LOG.lifecycle('Creating a Nexus staging repository at {} (profile {}, description `{}`)', url, profileId, description)
            String repositoryId = nexus.start(profileId, description)
            state = new PublishState(type: PublishState.NEXUS, id: repositoryId, url: url, description: description,
                    profileId: profileId, phase: PublishState.UPLOADING)
            Files.deleteIfExists(manifestFile(repositoryId))
            state.write(configuration.stateFile)
            LOG.lifecycle('Created the Nexus staging repository {}', repositoryId)
        }

        RepositoryAccess repository = new HttpRepositoryAccess(transport, nexus.deployUrl(state.id), nexusCredentials())
        new ParallelUploader(repository, configuration.parallelism, new UploadManifest(manifestFile(state.id)))
                .upload(staged.filesWithout(nexusSkippedChecksums()))

        LOG.lifecycle('Closing the Nexus staging repository {}', state.id)
        nexus.close(state.id, description)
        nexus.awaitState(state.id, StagingRepository.CLOSED, configuration.transitionTimeout, configuration.pollInterval)
        state.phase = PublishState.UPLOADED
        state.write(configuration.stateFile)
        LOG.lifecycle('The Nexus staging repository {} is closed and ready to be verified. Release it with the ' +
                '`releasePublications` task, or discard it with `dropPublications`.', state.id)
    }

    /** The staging repository of an upload of the same release that failed half way, if it is still open */
    private PublishState resumable(NexusStagingClient nexus, String url, String description) {
        PublishState state = PublishState.read(configuration.stateFile)
        if (state == null || state.type != PublishState.NEXUS || state.phase != PublishState.UPLOADING ||
                state.url != url || state.description != description || !state.id) {
            return null
        }
        StagingRepository repository = nexus.repository(state.id)
        repository != null && repository.type == StagingRepository.OPEN && !repository.transitioning ? state : null
    }

    private Path manifestFile(String repositoryId) {
        configuration.workDirectory.resolve("uploaded-${repositoryId.replaceAll(/[^A-Za-z0-9._-]/, '_')}.txt")
    }

    private Collection<String> nexusSkippedChecksums() {
        configuration.nexusSha2Checksums ? [] as List<String> : SHA2
    }

    private HttpCredentials nexusCredentials() {
        HttpCredentials.basic(
                require(configuration.nexusUsername, 'NEXUS_PUBLISH_USERNAME', 'nexusPublishUsername', PublishType.NEXUS_PUBLISH),
                require(configuration.nexusPassword, 'NEXUS_PUBLISH_PASSWORD', 'nexusPublishPassword', PublishType.NEXUS_PUBLISH))
    }

    // ---------------------------------------------------------------- Nexus 3 staging

    private void uploadToNexus3Staging(StagedRepository staged) {
        PublishType type = PublishType.NEXUS3_PUBLISH
        String url = nexus3Url()
        Nexus3Client nexus3 = nexus3Client(url)
        String stagingRepository = require(configuration.nexus3StagingRepository, 'NEXUS3_PUBLISH_STAGING_REPOSITORY', 'nexus3PublishStagingRepository', type)
        String releaseRepository = require(configuration.nexus3ReleaseRepository, 'NEXUS3_PUBLISH_RELEASE_REPOSITORY', 'nexus3PublishReleaseRepository', type)
        if (stagingRepository == releaseRepository) {
            throw new InvalidUserDataException("The Nexus 3 staging and release repositories are both `${stagingRepository}`: a release is staged in one " +
                    'repository and moved to another when it is released.')
        }
        String tag = nexus3Tag(staged)
        if (nexus3.tagExists(tag)) {
            if (nexus3.count(tag, stagingRepository) > 0 || nexus3.count(tag, releaseRepository) > 0) {
                throw new InvalidUserDataException("The Nexus tag ${tag} is already used by components in ${stagingRepository} or ${releaseRepository}. " +
                        'A tag identifies one release: choose another with NEXUS3_PUBLISH_TAG, or drop the earlier release first.')
            }
        } else {
            LOG.lifecycle('Creating the Nexus tag {} at {}', tag, url)
            nexus3.createTag(tag, [description: defaultDescription(staged), createdBy: 'grails-publish-gradle-plugin'] as Map<String, String>)
        }
        PublishState state = new PublishState(type: PublishState.NEXUS3, id: tag, url: url, description: defaultDescription(staged),
                stagingRepository: stagingRepository, releaseRepository: releaseRepository, phase: PublishState.UPLOADING)
        state.write(configuration.stateFile)

        RepositoryAccess repository = new HttpRepositoryAccess(transport, nexus3.repositoryUrl(stagingRepository), nexus3Credentials())
        List<StagedFile> files = MavenMetadataMerger.merge(staged.filesWithout(SHA2), repository, configuration.parallelism)
        new ParallelUploader(repository, configuration.parallelism).upload(files)

        LOG.lifecycle('Tagging {} module{} in the Nexus repository {} with {}', staged.modules.size(), staged.modules.size() == 1 ? '' : 's', stagingRepository, tag)
        for (def module : staged.modules) {
            nexus3.associate(tag, stagingRepository, module.groupId, module.artifactId, module.version, configuration.transitionTimeout, configuration.pollInterval)
        }
        state.phase = PublishState.UPLOADED
        state.write(configuration.stateFile)
        LOG.lifecycle('The release is staged in the Nexus repository {} with the tag {} and ready to be verified. Move it to {} with the ' +
                '`releasePublications` task, or discard it with `dropPublications`.', stagingRepository, tag, releaseRepository)
    }

    /** The configured tag, or one made of the build's name, the version and the time, in the characters Nexus allows */
    private String nexus3Tag(StagedRepository staged) {
        String tag = configuration.nexus3Tag
        if (!tag) {
            tag = "${configuration.buildName ?: staged.modules.first().artifactId}-${staged.commonVersion ?: 'release'}-${new Date().format('yyyyMMddHHmmss')}"
            tag = tag.replaceAll(/[^A-Za-z0-9_.-]/, '-').replaceAll(/^[_.]+/, '')
        }
        if (!(tag ==~ /[A-Za-z0-9-][A-Za-z0-9_.-]{0,255}/)) {
            throw new InvalidUserDataException("`${tag}` is not a valid Nexus tag: use up to 256 letters, digits, underscores, hyphens and dots, " +
                    'not starting with an underscore or a dot.')
        }
        tag
    }

    private String nexus3Url() {
        require(configuration.nexus3Url, 'NEXUS3_PUBLISH_URL', 'nexus3PublishUrl', PublishType.NEXUS3_PUBLISH)
    }

    private Nexus3Client nexus3Client(String url) {
        requireSecure(toUri(url))
        new Nexus3Client(transport, url, nexus3Credentials())
    }

    private HttpCredentials nexus3Credentials() {
        HttpCredentials.basic(
                require(configuration.nexus3Username, 'NEXUS3_PUBLISH_USERNAME', 'nexus3PublishUsername', PublishType.NEXUS3_PUBLISH),
                require(configuration.nexus3Password, 'NEXUS3_PUBLISH_PASSWORD', 'nexus3PublishPassword', PublishType.NEXUS3_PUBLISH))
    }

    // ---------------------------------------------------------------- Maven Central

    private void uploadToCentral(StagedRepository staged) {
        CentralPortalClient central = centralClient()
        List<StagedFile> unsigned = staged.unsignedFiles
        if (unsigned) {
            throw new InvalidUserDataException("Maven Central only accepts signed releases, but ${unsigned.size()} staged file" +
                    "${unsigned.size() == 1 ? ' has' : 's have'} no signature (.asc), for example ${unsigned.first().path}. " +
                    'Configure a signing key (SIGNING_KEY with SIGNING_SECRET_KEY or SIGNING_KEYRING), and do not disable the Sign tasks.')
        }
        List<String> problems = CentralRequirements.check(staged)
        if (problems) {
            throw new InvalidUserDataException("Maven Central would reject this release; nothing was uploaded. ${problems.size()} problem" +
                    "${problems.size() == 1 ? '' : 's'}:\n  - ${problems.join('\n  - ')}")
        }
        String description = configuration.centralDescription ?: defaultDescription(staged)
        Path bundle = configuration.workDirectory.resolve('central-bundle.zip')
        List<StagedFile> bundled = CentralBundle.write(staged.files, bundle)
        LOG.lifecycle('Uploading a bundle of {} files ({} bytes) to Maven Central at {} as `{}` ({})', bundled.size(), Files.size(bundle),
                configuration.centralUrl, description, configuration.centralPublishingType)
        String deploymentId = central.upload(bundle, description, configuration.centralPublishingType)
        PublishState state = new PublishState(type: PublishState.CENTRAL, id: deploymentId, url: configuration.centralUrl,
                description: description, phase: PublishState.UPLOADING)
        state.write(configuration.stateFile)
        LOG.lifecycle('Maven Central created the deployment {}; waiting for it to be validated', deploymentId)

        boolean automatic = configuration.centralPublishingType == CentralPortalClient.AUTOMATIC
        Collection<String> wanted = automatic ?
                [CentralDeployment.PUBLISHING, CentralDeployment.PUBLISHED] : [CentralDeployment.VALIDATED]
        CentralDeployment deployment = central.awaitState(deploymentId, wanted, configuration.transitionTimeout, configuration.pollInterval)
        state.phase = automatic ? PublishState.RELEASED : PublishState.UPLOADED
        state.write(configuration.stateFile)
        if (automatic) {
            LOG.lifecycle('The Maven Central deployment {} is validated and {}. It can no longer be dropped.', deploymentId,
                    deployment.deploymentState == CentralDeployment.PUBLISHED ? 'published' : 'being published')
        } else {
            LOG.lifecycle('The Maven Central deployment {} is validated and ready to be verified. Publish it with the ' +
                    '`releasePublications` task, or discard it with `dropPublications`.', deploymentId)
        }
    }

    private CentralPortalClient centralClient() {
        String url = require(configuration.centralUrl, 'CENTRAL_PUBLISH_URL', 'centralPublishUrl', PublishType.CENTRAL_PUBLISH)
        requireSecure(toUri(url))
        new CentralPortalClient(transport, url, HttpCredentials.centralToken(requireCentralUsername(), requireCentralPassword()))
    }

    private String requireCentralUsername() {
        require(configuration.centralUsername, 'CENTRAL_PUBLISH_USERNAME', 'centralPublishUsername', PublishType.CENTRAL_PUBLISH)
    }

    private String requireCentralPassword() {
        require(configuration.centralPassword, 'CENTRAL_PUBLISH_PASSWORD', 'centralPublishPassword', PublishType.CENTRAL_PUBLISH)
    }

    // ---------------------------------------------------------------- release, drop, status

    /** Makes an uploaded release public: releases the Nexus staging repository, or publishes the Central deployment */
    void release() {
        PublishState state = requireState('release')
        if (state.type == PublishState.NEXUS3) {
            // Nexus 3 has no notion of a complete staged release: it would move whatever carries the tag so far
            if (state.phase == PublishState.UPLOADING) {
                throw new InvalidUserDataException("The upload of the release tagged ${state.id} did not complete, so it is not released: " +
                        'only part of it is uploaded and tagged. Drop it with `dropPublications` and upload it again.')
            }
            Nexus3Client nexus3 = nexus3Client(state.url)
            LOG.lifecycle('Moving the release tagged {} from the Nexus repository {} to {}', state.id, state.stagingRepository, state.releaseRepository)
            int moved = nexus3.move(state.id, state.stagingRepository, state.releaseRepository)
            LOG.lifecycle('Moved {} component{} to the Nexus repository {}', moved, moved == 1 ? '' : 's', state.releaseRepository)
        } else if (state.type == PublishState.CENTRAL) {
            CentralPortalClient central = centralClient()
            CentralDeployment deployment = central.status(state.id)
            if (deployment.deploymentState in [CentralDeployment.PUBLISHING, CentralDeployment.PUBLISHED]) {
                LOG.lifecycle('The Maven Central deployment {} is already {}', state.id, deployment.deploymentState)
            } else {
                if (deployment.deploymentState != CentralDeployment.VALIDATED) {
                    throw new InvalidUserDataException("The Maven Central deployment ${state.id} is ${deployment.deploymentState}; " +
                            'only a VALIDATED deployment can be published.' + errorList(deployment.errors))
                }
                LOG.lifecycle('Publishing the Maven Central deployment {}. This cannot be undone.', state.id)
                central.publish(state.id)
                deployment = central.awaitState(state.id, [CentralDeployment.PUBLISHING, CentralDeployment.PUBLISHED],
                        configuration.transitionTimeout, configuration.pollInterval)
                LOG.lifecycle('The Maven Central deployment {} is {}', state.id, deployment.deploymentState)
            }
        } else {
            NexusStagingClient nexus = nexusClient(state)
            StagingRepository repository = nexus.repository(state.id)
            if (repository == null) {
                throw new InvalidUserDataException("The Nexus staging repository ${state.id} does not exist at ${state.url}. " +
                        'It may have been released or dropped already.')
            }
            if (repository.type == StagingRepository.RELEASED) {
                LOG.lifecycle('The Nexus staging repository {} is already released', state.id)
            } else {
                if (repository.type != StagingRepository.CLOSED || repository.transitioning) {
                    throw new InvalidUserDataException("The Nexus staging repository ${repository} cannot be released: only a closed repository can.")
                }
                LOG.lifecycle('Releasing the Nexus staging repository {}. This cannot be undone.', state.id)
                nexus.release(state.id, state.description ?: repository.description)
                // Nexus drops a repository once it is released
                nexus.awaitState(state.id, StagingRepository.RELEASED, configuration.transitionTimeout, configuration.pollInterval, true)
                LOG.lifecycle('The Nexus staging repository {} is released', state.id)
            }
        }
        recordPhase(state, PublishState.RELEASED)
    }

    /** Discards an uploaded release that has not been released */
    void drop() {
        PublishState state = requireState('drop')
        if (state.type == PublishState.NEXUS3) {
            Nexus3Client nexus3 = nexus3Client(state.url)
            // only ever from the staging repository: what was moved to the release repository is released
            int deleted = nexus3.delete(state.id, state.stagingRepository)
            if (deleted == 0) {
                int released = nexus3.count(state.id, state.releaseRepository)
                if (released > 0) {
                    throw new InvalidUserDataException("The release tagged ${state.id} is in the Nexus repository ${state.releaseRepository} " +
                            "(${released} component${released == 1 ? '' : 's'}): it is released and is not dropped.")
                }
                LOG.lifecycle('Nothing tagged {} is in the Nexus repository {}; there is nothing to drop', state.id, state.stagingRepository)
            } else {
                LOG.lifecycle('Deleted {} component{} tagged {} from the Nexus repository {}', deleted, deleted == 1 ? '' : 's', state.id, state.stagingRepository)
            }
            nexus3.deleteTag(state.id)
        } else if (state.type == PublishState.CENTRAL) {
            CentralPortalClient central = centralClient()
            CentralDeployment deployment = central.status(state.id)
            if (deployment.deploymentState in [CentralDeployment.PUBLISHING, CentralDeployment.PUBLISHED]) {
                throw new InvalidUserDataException("The Maven Central deployment ${state.id} is ${deployment.deploymentState} and can no longer be dropped: " +
                        'a release published to Maven Central is permanent.')
            }
            if (!(deployment.deploymentState in [CentralDeployment.VALIDATED, CentralDeployment.FAILED])) {
                deployment = central.awaitState(state.id, [CentralDeployment.VALIDATED, CentralDeployment.FAILED],
                        configuration.transitionTimeout, configuration.pollInterval)
            }
            LOG.lifecycle('Dropping the Maven Central deployment {} ({})', state.id, deployment.deploymentState)
            central.drop(state.id)
            LOG.lifecycle('The Maven Central deployment {} is dropped', state.id)
        } else {
            NexusStagingClient nexus = nexusClient(state)
            StagingRepository repository = nexus.repository(state.id)
            if (repository == null) {
                LOG.lifecycle('The Nexus staging repository {} does not exist at {}; there is nothing to drop', state.id, state.url)
            } else if (repository.type == StagingRepository.RELEASED) {
                throw new InvalidUserDataException("The Nexus staging repository ${state.id} is released and can no longer be dropped.")
            } else {
                LOG.lifecycle('Dropping the Nexus staging repository {}', repository)
                nexus.drop(state.id, state.description ?: repository.description)
                LOG.lifecycle('The Nexus staging repository {} is dropped', state.id)
            }
        }
        recordPhase(state, PublishState.DROPPED)
    }

    /** Reports the remote state of the uploaded release */
    String status() {
        PublishState state = requireState('report on')
        String report
        if (state.type == PublishState.NEXUS3) {
            Nexus3Client nexus3 = nexus3Client(state.url)
            int staged = nexus3.count(state.id, state.stagingRepository)
            int released = nexus3.count(state.id, state.releaseRepository)
            report = "Nexus tag ${state.id}: ${staged} component${staged == 1 ? '' : 's'} staged in ${state.stagingRepository}, " +
                    "${released} released in ${state.releaseRepository}"
        } else if (state.type == PublishState.CENTRAL) {
            CentralDeployment deployment = centralClient().status(state.id)
            report = "Maven Central deployment ${deployment.deploymentId}: ${deployment.deploymentState}" +
                    (deployment.deploymentName ? " (${deployment.deploymentName})" : '') + errorList(deployment.errors)
        } else {
            NexusStagingClient nexus = nexusClient(state)
            StagingRepository repository = nexus.repository(state.id)
            report = repository == null ?
                    "Nexus staging repository ${state.id}: does not exist at ${state.url} (released or dropped)" :
                    "Nexus staging repository ${repository.repositoryId}: ${repository.type}" +
                            (repository.transitioning ? ' (transitioning)' : '') +
                            (repository.description ? " (${repository.description})" : '')
        }
        LOG.lifecycle(report)
        report
    }

    private NexusStagingClient nexusClient(PublishState state) {
        requireSecure(toUri(state.url))
        new NexusStagingClient(transport, state.url, nexusCredentials())
    }

    /**
     * The release to act on: the explicitly given staging repository or deployment id, else what the last upload of
     * this build recorded.
     */
    private PublishState requireState(String action) {
        PublishState recorded = configuration.stateFile != null ? PublishState.read(configuration.stateFile) : null
        if (configuration.deploymentId) {
            if (recorded != null && recorded.id == configuration.deploymentId) {
                return recorded
            }
            PublishType type = configuration.releasePublishType
            if (type == PublishType.CENTRAL_PUBLISH) {
                return new PublishState(type: PublishState.CENTRAL, id: configuration.deploymentId, url: configuration.centralUrl)
            }
            if (type == PublishType.NEXUS3_PUBLISH) {
                return new PublishState(type: PublishState.NEXUS3, id: configuration.deploymentId, url: nexus3Url(),
                        stagingRepository: require(configuration.nexus3StagingRepository, 'NEXUS3_PUBLISH_STAGING_REPOSITORY', 'nexus3PublishStagingRepository', type),
                        releaseRepository: require(configuration.nexus3ReleaseRepository, 'NEXUS3_PUBLISH_RELEASE_REPOSITORY', 'nexus3PublishReleaseRepository', type))
            }
            if (type == PublishType.NEXUS_PUBLISH) {
                return new PublishState(type: PublishState.NEXUS, id: configuration.deploymentId,
                        url: require(configuration.nexusUrl, 'NEXUS_PUBLISH_URL', 'nexusPublishUrl', type), description: configuration.nexusDescription)
            }
            throw new InvalidUserDataException("There is nothing to ${action}: releases published with ${type} are complete once uploaded.")
        }
        if (recorded == null || !recorded.id) {
            throw new InvalidUserDataException("There is no uploaded release to ${action}: this build has no record of one " +
                    "(${configuration.stateFile}). Run `uploadPublications` first, or name the Nexus staging repository, Nexus 3 tag or Maven Central " +
                    'deployment with GRAILS_PUBLISH_DEPLOYMENT_ID (or the property grailsPublishDeploymentId).')
        }
        recorded
    }

    private void recordPhase(PublishState state, String phase) {
        PublishState recorded = configuration.stateFile != null ? PublishState.read(configuration.stateFile) : null
        if (recorded != null && recorded.id == state.id) {
            recorded.phase = phase
            recorded.write(configuration.stateFile)
        }
    }

    // ---------------------------------------------------------------- helpers

    private String defaultDescription(StagedRepository staged) {
        if (staged.modules.size() == 1) {
            return staged.modules.first().toString()
        }
        String version = staged.commonVersion
        "${configuration.buildName ?: staged.groupIds.first()}${version ? ':' + version : ''}"
    }

    private static HttpCredentials optionalBasic(String username, String password) {
        username && password ? HttpCredentials.basic(username, password) : null
    }

    private static String require(String value, String environmentVariable, String property, PublishType type) {
        if (!value?.trim()) {
            throw new InvalidUserDataException("${type} needs ${environmentVariable} (or the property ${property}), which is not set. " +
                    'The Grails Publish plugin never chooses a location to publish to by itself.')
        }
        value.trim()
    }

    /**
     * The directory of a repository given as a {@code file:} URL or as a plain path (as Gradle accepts for the url
     * of a repository), or null if the location is a URL of another scheme.
     */
    private Path localDirectory(String location) {
        String trimmed = location.trim()
        if (trimmed.startsWith('file:')) {
            return Path.of(URI.create(trimmed))
        }
        // a scheme is at least two characters, which tells it from a Windows drive letter
        if (trimmed ==~ /^[A-Za-z][A-Za-z0-9+.-]+:.*/) {
            return null
        }
        Path path = Path.of(trimmed)
        path.absolute || configuration.baseDirectory == null ? path : configuration.baseDirectory.resolve(path)
    }

    private static URI toUri(String url) {
        try {
            URI uri = URI.create(url.trim())
            if (!uri.scheme) {
                throw new IllegalArgumentException('it has no scheme')
            }
            return uri
        } catch (IllegalArgumentException e) {
            throw new InvalidUserDataException("`${url}` is not a valid repository URL: ${e.message}")
        }
    }

    /** Credentials and artifacts are not sent over plain http, except to this machine */
    private void requireSecure(URI uri) {
        if (!(uri.scheme in ['http', 'https'])) {
            throw new InvalidUserDataException("Cannot publish to ${uri}: the plugin uploads to https repositories and to directories " +
                    "(a path or a file: URL). Other transports, such as ${uri.scheme}, are not supported.")
        }
        if (uri.scheme == 'https' || configuration.allowInsecureProtocol) {
            return
        }
        if (uri.scheme == 'http' && uri.host in ['localhost', '127.0.0.1', '[::1]', '::1']) {
            return
        }
        throw new InvalidUserDataException("Refusing to publish to ${uri} over ${uri.scheme}: use https, or set the property " +
                'grailsPublishAllowInsecureProtocol=true to allow it.')
    }

    private static String errorList(List<String> errors) {
        errors ? "\n  - ${errors.join('\n  - ')}" : ''
    }
}
