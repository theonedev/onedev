package io.onedev.server.plugin.pack.maven;

import static io.onedev.server.model.Pack.PROP_NAME;
import static io.onedev.server.model.Pack.PROP_PROJECT;
import static io.onedev.server.model.Pack.PROP_TYPE;
import static io.onedev.server.model.Pack.PROP_VERSION;
import static io.onedev.server.plugin.pack.maven.MavenPackSupport.TYPE;
import static io.onedev.server.util.IOUtils.copyWithMaxSize;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toList;
import static jakarta.servlet.http.HttpServletResponse.SC_BAD_REQUEST;
import static jakarta.servlet.http.HttpServletResponse.SC_CONFLICT;
import static jakarta.servlet.http.HttpServletResponse.SC_CREATED;
import static jakarta.servlet.http.HttpServletResponse.SC_NOT_ACCEPTABLE;
import static jakarta.servlet.http.HttpServletResponse.SC_NOT_FOUND;
import static jakarta.servlet.http.HttpServletResponse.SC_OK;
import static jakarta.ws.rs.core.HttpHeaders.LAST_MODIFIED;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Date;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.ws.rs.core.MediaType;

import org.apache.shiro.authz.UnauthorizedException;
import org.dom4j.Document;
import org.dom4j.DocumentHelper;
import io.onedev.server.persistence.dao.Restrictions;
import org.joda.time.DateTime;
import org.joda.time.format.DateTimeFormat;
import org.joda.time.format.DateTimeFormatter;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.LockUtils;
import io.onedev.commons.utils.StringUtils;
import io.onedev.server.event.ListenerRegistry;
import io.onedev.server.event.project.pack.PackPublished;
import io.onedev.server.exception.HttpResponseAwareException;
import io.onedev.server.model.Build;
import io.onedev.server.model.Pack;
import io.onedev.server.model.PackBlob;
import io.onedev.server.model.Project;
import io.onedev.server.pack.PackHandler;
import io.onedev.server.persistence.SessionService;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.BuildService;
import io.onedev.server.service.PackBlobReferenceService;
import io.onedev.server.service.PackBlobService;
import io.onedev.server.service.PackService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.util.Digest;
import io.onedev.server.util.Pair;

@Singleton
public class MavenPackHandler implements PackHandler {

	public static final String HANDLER_ID = "maven";
	
	private static final int MAX_CHECKSUM_LEN = 1000;

	static final String NONE = "<$NONE$>";

	static final String FILE_METADATA = "maven-metadata.xml";

	private static final DateTimeFormatter LAST_UPDATED_FORMATTER = 
			DateTimeFormat.forPattern("yyyyMMddHHmmss");

	private static final String EXT_SHA1 = ".sha1";

	private static final String EXT_MD5 = ".md5";

	private static final String EXT_SHA256 = ".sha256";

	private static final String EXT_SHA512 = ".sha512";
	
	private static final String EXT_XML = ".xml";
	
	private static final String EXT_JAR = ".jar";

	private static final String VERSION_SUFFIX_SNAPSHOT = "-SNAPSHOT";
	
	private static final String CONTENT_TYPE_JAR = "application/java-archive";

	private final SessionService sessionService;
	
	private final TransactionService transactionService;
	
	private final PackBlobService packBlobService;
	
	private final PackService packService;
	
	private final PackBlobReferenceService packBlobReferenceService;
	
	private final ProjectService projectService;
	
	private final ListenerRegistry listenerRegistry;
	
	private final BuildService buildService;
	
	@Inject
	public MavenPackHandler(SessionService sessionService, TransactionService transactionService,
							PackBlobService packBlobService, PackService packService,
							PackBlobReferenceService packBlobReferenceService,
							ProjectService projectService, ListenerRegistry listenerRegistry,
							BuildService buildService) {
		this.sessionService = sessionService;
		this.transactionService = transactionService;
		this.packBlobService = packBlobService;
		this.packService = packService;
		this.packBlobReferenceService = packBlobReferenceService;
		this.projectService = projectService;
		this.listenerRegistry = listenerRegistry;
		this.buildService = buildService;
	}
	
	@Override
	public String getHandlerId() {
		return HANDLER_ID;
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, Long projectId, 
						Long buildId, List<String> pathSegments) {
		var method = request.getMethod();
		
		var isHead = method.equals("HEAD");
		var isGet = method.equals("GET");
		
		if (pathSegments.isEmpty())
			throw new HttpResponseAwareException(SC_BAD_REQUEST, "No file name");
		var fileName = pathSegments.get(pathSegments.size() - 1);
		pathSegments = pathSegments.subList(0, pathSegments.size() - 1);
		if (pathSegments.isEmpty())
			throw new HttpResponseAwareException(SC_BAD_REQUEST, "No GAV info");
		var prevSegment = pathSegments.get(pathSegments.size() - 1);
		pathSegments = pathSegments.subList(0, pathSegments.size() - 1);
		if (fileName.startsWith(FILE_METADATA)) {
			if (prevSegment.endsWith(VERSION_SUFFIX_SNAPSHOT)) {
				var pair = getGroupIdAndArtifactId(pathSegments);
				if (isGet || isHead) 
					serveBlob(response, isGet, projectId, pair.getLeft(), pair.getRight(), prevSegment, fileName);
				else 
					uploadBlob(request, response, projectId, buildId, pair.getLeft(), pair.getRight(), prevSegment, fileName);
			} else if (pathSegments.isEmpty()) {
				if (isGet || isHead)
					serveBlob(response, isGet, projectId, prevSegment, null, null, fileName);
				else
					uploadBlob(request, response, projectId, buildId, prevSegment, null, null, fileName);					
			} else {
				var groupId = getGroupId(pathSegments);
				var versionInfos = sessionService.call(() -> {
					var project = checkProject(projectId, false);
					var packs = queryByGAWithV(project, groupId, prevSegment);
					if (!packs.isEmpty() && fileName.equals(FILE_METADATA) && !isHead && !isGet) {
						var latestPack = packs.get(packs.size()-1);
						listenerRegistry.post(new PackPublished(latestPack));
					}
					return packs.stream().map(it -> new Pair<>(it.getVersion(), it.getPublishDate())).collect(toList());
				});
				if (!versionInfos.isEmpty()) {
					if (isGet || isHead) {
						if (!getBlobName(fileName).equals(FILE_METADATA))
							throw new HttpResponseAwareException(SC_NOT_FOUND, "Unknown file");
						var latestVersionInfo = versionInfos.get(versionInfos.size()-1);
						Document metadata = DocumentHelper.createDocument();
						var metadataElement = metadata.addElement("metadata");
						metadataElement.addElement("groupId").setText(groupId);
						metadataElement.addElement("artifactId").setText(prevSegment);
						var versioningElement = metadataElement.addElement("versioning");
						versioningElement.addElement("latest").setText(latestVersionInfo.getLeft());
						String release = null;
						for (var i = versionInfos.size()-1; i>=0; i--) {
							var versionInfo = versionInfos.get(i);
							if (!versionInfo.getLeft().endsWith(VERSION_SUFFIX_SNAPSHOT)) {
								release = versionInfo.getLeft();
								break;
							}
						}
						if (release != null)
							versioningElement.addElement("release").setText(release);
						versioningElement.addElement("lastUpdated").setText(
								LAST_UPDATED_FORMATTER.print(new DateTime(latestVersionInfo.getRight().getTime())));
						var versionsElement = versioningElement.addElement("versions");
						for (var version: versionInfos) 
							versionsElement.addElement("version").setText(version.getLeft());
						
						var bytes = metadata.asXML().getBytes(UTF_8);
						response.setDateHeader(LAST_MODIFIED, latestVersionInfo.getRight().getTime());
						if (fileName.equals(FILE_METADATA)) {
							response.setStatus(SC_OK);
							response.setContentType(MediaType.APPLICATION_XML);
							response.setContentLength(bytes.length);
							if (isGet) {
								try {
									response.getOutputStream().write(bytes);
								} catch (IOException e) {
									throw new RuntimeException(e);
								}
							}
						} else {
							String checksum;
							if (fileName.endsWith(EXT_SHA256))
								checksum = Digest.sha256Of(bytes).getHash();
							else if (fileName.endsWith(EXT_MD5))
								checksum = Digest.md5Of(bytes).getHash();
							else if (fileName.endsWith(EXT_SHA1))
								checksum = Digest.sha1Of(bytes).getHash();
							else
								checksum = Digest.sha512Of(bytes).getHash();
							var checksumBytes = checksum.getBytes(UTF_8);
							response.setStatus(SC_OK);
							response.setContentType(MediaType.TEXT_PLAIN);
							response.setContentLength(checksumBytes.length);
							if (isGet) {
								try {
									response.getOutputStream().write(checksumBytes);
								} catch (IOException e) {
									throw new RuntimeException(e);
								}
							}
						}
					} else {
						// Ignore as we will generate metadata from existing versions
						response.setStatus(SC_OK);
					}
				} else if (isGet || isHead) {
					serveBlob(response, isGet, projectId, groupId + "." + prevSegment, 
							null, null, fileName);
				} else {
					uploadBlob(request, response, projectId, buildId, groupId + "." + prevSegment,
							null, null, fileName);
				}
			}
		} else {
			var pair = getGroupIdAndArtifactId(pathSegments);
			if (isGet || isHead) 
				serveBlob(response, isGet, projectId, pair.getLeft(), pair.getRight(), prevSegment, fileName);
			else 
				uploadBlob(request, response, projectId, buildId, pair.getLeft(), pair.getRight(), prevSegment, fileName);
		}
	}

	@Override
	public String getApiKey(HttpServletRequest request) {
		return null;
	}

	private String getBlobName(String fileName) {
		if (fileName.endsWith(EXT_MD5) || fileName.endsWith(EXT_SHA1) 
				|| fileName.endsWith(EXT_SHA256) || fileName.endsWith(EXT_SHA512)) {
			return StringUtils.substringBeforeLast(fileName, ".");
		} else {
			return fileName;
		}
	}
	
	private String getNonSha256Hash(PackBlob packBlob, String fileName) {
		if (fileName.endsWith(EXT_SHA512))
			return packBlobService.getSha512Hash(packBlob);
		else if (fileName.endsWith(EXT_MD5))
			return packBlobService.getMd5Hash(packBlob);
		else 
			return packBlobService.getSha1Hash(packBlob);
	}

	private void serveBlob(HttpServletResponse response, boolean isGet, Long projectId,
						   String groupId, @Nullable String artifactId,
						   @Nullable String version, String fileName) {
		var packInfo = sessionService.call(() -> {
			var project = checkProject(projectId, false);
			var pack = findPack(project, groupId, artifactId, version);
			if (pack != null)
				return new Pair<>((MavenData)pack.getData(), pack.getPublishDate());
			else 
				return null;
		});
		if (packInfo != null) {
			var blobName = getBlobName(fileName);
			MavenData data = packInfo.getLeft();
			var sha256BlobHash = data.getSha256BlobHashes().get(blobName);
			if (sha256BlobHash != null) {
				try {
					if (!blobName.equals(fileName)) { // serve checksum
						String blobHash;
						if (fileName.endsWith(EXT_SHA256)) {
							blobHash = sha256BlobHash;
						} else {
							blobHash = sessionService.call(() -> {
								PackBlob packBlob;
								if ((packBlob = packBlobService.checkPackBlob(projectId, sha256BlobHash)) != null) 
									return getNonSha256Hash(packBlob, fileName);
								else 
									throw new HttpResponseAwareException(SC_NOT_FOUND);
							});
						}
						var bytes = blobHash.getBytes(UTF_8);
						response.setStatus(SC_OK);
						response.setContentType(MediaType.TEXT_PLAIN);
						response.setContentLength(bytes.length);
						response.setDateHeader(LAST_MODIFIED, packInfo.getRight().getTime());
						if (isGet)
							response.getOutputStream().write(bytes);
					} else {
						var packBlobInfo = sessionService.call(() -> {
							PackBlob packBlob;
							if ((packBlob = packBlobService.checkPackBlob(projectId, sha256BlobHash)) != null) 
								return new Pair<>(packBlob.getProject().getId(), packBlob.getSize());
							else
								throw new HttpResponseAwareException(SC_NOT_FOUND);
						});
						response.setStatus(SC_OK);
						response.setContentLengthLong(packBlobInfo.getRight());
						response.setDateHeader(LAST_MODIFIED, packInfo.getRight().getTime());
						if (fileName.endsWith(EXT_XML))
							response.setContentType(MediaType.APPLICATION_XML);
						else if (fileName.endsWith(EXT_JAR))
							response.setContentType(CONTENT_TYPE_JAR);
						if (isGet) {
							packBlobService.downloadBlob(packBlobInfo.getLeft(), sha256BlobHash, 
									response.getOutputStream());
						}
					}
				} catch (IOException e) {
					throw new RuntimeException(e);
				}
			} else {
				throw new HttpResponseAwareException(SC_NOT_FOUND, "Unknown file");
			}
		} else {
			throw new HttpResponseAwareException(SC_NOT_FOUND, "Unknown GAV");
		}
	}
	
	private void uploadBlob(HttpServletRequest request, HttpServletResponse response,
							Long projectId, Long buildId, String groupId, @Nullable String artifactId, 
							@Nullable String version, String fileName) {
		sessionService.run(() -> {
			checkProject(projectId, true);
		});
		try (var is = request.getInputStream()) {
			var lockName = "update-pack:" + projectId + ":" + TYPE + ":" + groupId;
			if (artifactId != null && version != null)
				lockName += ":" + artifactId + ":" + version;
			var blobName = getBlobName(fileName);
			if (!blobName.equals(fileName)) { // checksum verification
				var baos = new ByteArrayOutputStream();
				var copied = copyWithMaxSize(is, baos, MAX_CHECKSUM_LEN);
				if (copied == -1)
					throw new HttpResponseAwareException(SC_NOT_ACCEPTABLE, "Checksum exceeds maximum size: " + MAX_CHECKSUM_LEN);
				var checksum = new String(baos.toByteArray(), UTF_8);
				LockUtils.run(lockName, () -> transactionService.run(() -> {
					var project = projectService.load(projectId);
					Pack pack = findPack(project, groupId, artifactId, version);
					if (pack != null) {
						MavenData data = (MavenData) pack.getData();
						var sha256BlobHash = data.getSha256BlobHashes().get(blobName);
						if (sha256BlobHash != null) {
							PackBlob packBlob;
							if ((packBlob = packBlobService.checkPackBlob(projectId, sha256BlobHash)) != null) {
								String blobHash;
								if (fileName.endsWith(EXT_SHA256))
									blobHash = sha256BlobHash;
								else
									blobHash = getNonSha256Hash(packBlob, fileName);
								if (blobHash.equals(checksum)) {
									packBlobReferenceService.createIfNotExist(pack, packBlob);
									response.setStatus(SC_OK);
								} else {
									throw new HttpResponseAwareException(SC_BAD_REQUEST, "Checksum verification failed");
								}
							} else {
								throw new HttpResponseAwareException(SC_BAD_REQUEST);
							}
						} else {
							throw new HttpResponseAwareException(SC_BAD_REQUEST, "Unknown file to verify checksum");
						}
					} else {
						throw new HttpResponseAwareException(SC_BAD_REQUEST, "Unknown GAV to verify checksum");
					}
				}));			
			} else {
				var packBlobId = packBlobService.uploadBlob(projectId, is, null);
				var sha256BlobHash = sessionService.call(() -> packBlobService.load(packBlobId).getSha256Hash());
				LockUtils.run(lockName, () -> transactionService.run(() -> {
					var project = projectService.load(projectId);
					Pack pack = findPack(project, groupId, artifactId, version);
					if (pack == null) {
						pack = new Pack();
						pack.setProject(project);
						pack.setType(TYPE);
						pack.setName(getName(groupId, artifactId));
						pack.setVersion(version != null? version: NONE);
						pack.setPrerelease(version != null && version.endsWith(VERSION_SUFFIX_SNAPSHOT));
						pack.setData(new MavenData());
					}
					
					Build build = null;
					if (buildId != null)
						build = buildService.load(buildId);
					pack.setBuild(build);
					pack.setUser(SecurityUtils.getUser());
					pack.setPublishDate(new Date());
					MavenData data = (MavenData) pack.getData();
					var prevSha256BlobHash = data.getSha256BlobHashes().get(blobName);
					if (version != null
							&& !version.endsWith(VERSION_SUFFIX_SNAPSHOT)
							&& prevSha256BlobHash != null
							&& !prevSha256BlobHash.equals(sha256BlobHash)) {
						throw new HttpResponseAwareException(SC_CONFLICT, "Can not redeploy package: "
								+ pack.getName() + ":" + pack.getVersion());
					}
					data.getSha256BlobHashes().put(blobName, sha256BlobHash);
					packService.createOrUpdate(pack, null, false);
					if (prevSha256BlobHash != null) {
						for (var blobReference: pack.getBlobReferences()) {
							if (blobReference.getPackBlob().getSha256Hash().equals(prevSha256BlobHash)) {
								packBlobReferenceService.delete(blobReference);
								break;
							}
						}
					}
					response.setStatus(SC_CREATED);
				}));
			}
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}
	
	private Project checkProject(Long projectId, boolean needsToWrite) {
		var project = projectService.load(projectId);
		if (!project.isPackManagement())
			throw new HttpResponseAwareException(SC_NOT_ACCEPTABLE, "Package management not enabled for project '" + project.getPath() + "'");
		else if (needsToWrite && !SecurityUtils.canWritePack(project))
			throw new UnauthorizedException("No package write permission for project: " + project.getPath());
		else if (!needsToWrite && !SecurityUtils.canReadPack(project))
			throw new UnauthorizedException("No package read permission for project: " + project.getPath());
		return project;
	}
	
	private String getName(String groupId, @Nullable String artifactId) {
		if (artifactId == null)
			artifactId = NONE;
		return groupId + ":" + artifactId;
	}
	
	private List<Pack> queryByGAWithV(Project project, String groupId, String artifactId) {
		var criteria = EntityCriteria.of(Pack.class);
		criteria.add(Restrictions.eq(PROP_PROJECT, project));
		criteria.add(Restrictions.eq(PROP_TYPE, TYPE));
		criteria.add(Restrictions.eq(PROP_NAME, getName(groupId, artifactId)));
		criteria.add(Restrictions.not(Restrictions.eq(PROP_VERSION, NONE)));
		return packService.query(criteria);
	}
	
	private Pack findPack(Project project, String groupId, @Nullable String artifactId,
						  @Nullable String version) {
		if (artifactId == null)
			artifactId = NONE;
		if (version == null)
			version = NONE;
		return packService.findByNameAndVersion(project, TYPE, getName(groupId, artifactId), version);
	}

	private Pair<String, String> getGroupIdAndArtifactId(List<String> pathSegments) {
		if (pathSegments.isEmpty())
			throw new HttpResponseAwareException(SC_BAD_REQUEST, "No artifact id");
		var artifactId = pathSegments.get(pathSegments.size()-1);
		pathSegments = pathSegments.subList(0, pathSegments.size()-1);
		return new Pair<>(getGroupId(pathSegments), artifactId);
	}

	private String getGroupId(List<String> pathSegments) {
		if (pathSegments.isEmpty())
			throw new HttpResponseAwareException(SC_BAD_REQUEST, "No group id");
		return StringUtils.join(pathSegments, ".");
	}

	@Override
	public List<String> normalize(List<String> pathSegments) {
		return pathSegments;
	}
	
}
