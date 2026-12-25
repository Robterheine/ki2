package com.valterc.ki2.update;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DownloadPackageUrlValidatorTest {

    @Test
    void initialDownloadUrl_allowsOfficialForkReleaseAsset() {
        assertTrue(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://github.com/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));
        assertTrue(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://github.com:443/Robterheine/ki2/releases/download/16.4-preview.1/ki2-release.apk"));
    }

    @Test
    void initialDownloadUrl_rejectsUntrustedOrMalformedUrls() {
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(null));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(""));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "http://github.com/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://evil.example.com/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://github.com/otheruser/ki2/releases/download/16.4/ki2-release.apk"));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://attacker@github.com/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://github.com/Robterheine/ki2/releases/download/../../evil.apk"));
        assertFalse(DownloadPackageTask.isValidInitialDownloadUrl(
                "https://github.com:8443/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));
    }

    @Test
    void redirectUrl_allowsGitHubAndGitHubUserContentSubdomainsOnly() {
        assertTrue(DownloadPackageTask.isValidRedirectUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/12345"));
        assertTrue(DownloadPackageTask.isValidRedirectUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/12345"));
        assertTrue(DownloadPackageTask.isValidRedirectUrl(
                "https://github.com/Robterheine/ki2/releases/download/16.4/ki2-release.apk"));

        assertFalse(DownloadPackageTask.isValidRedirectUrl(
                "http://objects.githubusercontent.com/github-production-release-asset/12345"));
        assertFalse(DownloadPackageTask.isValidRedirectUrl(
                "https://githubusercontent.com/asset.apk"));
        assertFalse(DownloadPackageTask.isValidRedirectUrl(
                "https://evilgithubusercontent.com/asset.apk"));
        assertFalse(DownloadPackageTask.isValidRedirectUrl(
                "https://attacker.example/asset.apk"));
    }
}
