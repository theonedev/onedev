package io.onedev.server.git.signatureverification.ssh;

import static io.onedev.server.web.translation.Translation._T;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.apache.sshd.common.digest.DigestUtils.getFingerPrint;

import java.io.IOException;
import java.io.StringReader;
import java.security.GeneralSecurityException;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.apache.commons.codec.digest.DigestUtils;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.signature.BuiltinSignatures;
import org.apache.sshd.common.util.buffer.BufferException;
import org.apache.sshd.common.util.buffer.ByteArrayBuffer;
import org.bouncycastle.util.encoders.DecoderException;
import org.bouncycastle.util.io.pem.PemReader;

import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.git.signatureverification.SignatureVerifier;
import io.onedev.server.git.signatureverification.VerificationResult;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.SshKeyService;

@Singleton
public class SshSignatureVerifier implements SignatureVerifier {

	private final SshKeyService sshKeyService;

	private final EmailAddressService emailAddressService;

	@Inject
	public SshSignatureVerifier(SshKeyService sshKeyService, EmailAddressService emailAddressService) {
		this.sshKeyService = sshKeyService;
		this.emailAddressService = emailAddressService;
	}

	@Override
	public VerificationResult verify(byte[] data, byte[] signatureData, String emailAddressValue) {
		var normalizedSignature = normalizePem(new String(signatureData, US_ASCII));
		try (var pemReader = new PemReader(new StringReader(normalizedSignature))) {
			var blob = new ByteArrayBuffer(pemReader.readPemObject().getContent());
			var magic = new byte[6];
			blob.getRawBytes(magic);
			if (!new String(magic, US_ASCII).equals("SSHSIG"))
				return new SshVerificationFailed(null, _T("Malformed ssh signature"));
			var version = blob.getUInt();
			if (version != 1)
				return new SshVerificationFailed(null, _T("Unsupported ssh signature version: ") + version);
			var publicKeyBytes = blob.getBytes();
			var keyType = new ByteArrayBuffer(publicKeyBytes).getString();
			var fingerprint = getFingerPrint(BuiltinDigests.sha256, publicKeyBytes);
			var keyInfo = new SshKeyInfo(keyType, fingerprint);

			var sshKey = sshKeyService.findByFingerprint(fingerprint);
			if (sshKey == null)
				return new SshVerificationFailed(keyInfo, _T("Signed with an unknown ssh key"));

			var emailAddress = emailAddressService.findByValue(emailAddressValue);
			if (emailAddress == null
					|| !emailAddress.isVerified()
					|| !emailAddress.getOwner().equals(sshKey.getOwner())) {
				return new SshVerificationFailed(keyInfo, _T("Not a verified email of signing ssh key owner"));
			}

			var namespace = blob.getString();
			if (!namespace.equals("git"))
				return new SshVerificationFailed(keyInfo, _T("Unexpected ssh signature namespace: ") + namespace);
			var reserved = blob.getBytes();
			var hashAlgorithm = blob.getString();
			byte[] hash;
			if (hashAlgorithm.equals("sha256"))
				hash = DigestUtils.sha256(data);
			else if (hashAlgorithm.equals("sha512"))
				hash = DigestUtils.sha512(data);
			else
				return new SshVerificationFailed(keyInfo, _T("Unexpected ssh signature hash algorithm: ") + hashAlgorithm);

			var sshSignature = blob.getBytes();
			var signatureAlgorithm = new ByteArrayBuffer(sshSignature).getString();
			var factory = BuiltinSignatures.resolveFactory(signatureAlgorithm);
			if (factory == null || !factory.isSupported())
				return new SshVerificationFailed(keyInfo, _T("Unsupported ssh signature algorithm: ") + signatureAlgorithm);
			if (!keyType.equals(KeyUtils.getCanonicalKeyType(signatureAlgorithm)))
				return new SshVerificationFailed(keyInfo, _T("Invalid ssh signature"));

			var signedData = new ByteArrayBuffer();
			signedData.putRawBytes(magic);
			signedData.putString(namespace);
			signedData.putBytes(reserved);
			signedData.putString(hashAlgorithm);
			signedData.putBytes(hash);

			var verifier = factory.create();
			verifier.initVerifier(null, new ByteArrayBuffer(publicKeyBytes).getRawPublicKey());
			verifier.update(null, signedData.getCompactData());
			// Security key signatures also include the authenticator flags and counter.
			if (verifier.verify(null, sshSignature))
				return new SshVerificationSuccessful(keyInfo);
			else
				return new SshVerificationFailed(keyInfo, _T("Invalid ssh signature"));
		} catch (IOException | BufferException | DecoderException | GeneralSecurityException e) {
			return new SshVerificationFailed(null, _T("Malformed ssh signature"));
		} catch (Exception e) {
			throw ExceptionUtils.unchecked(e);
		}
	}

	@Override
	public String getPrefix() {
		return "-----BEGIN SSH SIGNATURE-----";
	}

	private String normalizePem(String pem) {
		var lines = pem.split("\n");
		var result = new StringBuilder();
		for (var line : lines) {
			result.append(line.stripLeading()).append("\n");
		}
		return result.toString();
	}

}
