package com.decisionassistant.guidance;

import com.decisionassistant.common.InvalidDecisionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * BR-EVD-01, architecture Security baseline: 공개 HTTP(S)만 허용하고 인증 정보와 private/local host를 거절한다.
 * 실제 DNS 조회나 네트워크 요청을 하지 않는다. 정책은 IP literal만 검사하고 DNS 이름을 해석하지 않는다.
 */
class PublicUrlPolicyTest {
    private final PublicUrlPolicy policy = new PublicUrlPolicy();

    @Test
    void acceptsPublicHttpUrlsAndRejectsLocalOrCredentialedTargets() {
        assertThat(policy.validate("https://fdesign.example/product")).isEqualTo("https://fdesign.example/product");
        for (var url : java.util.List.of("http://[::1]/", "http://[fd00::1]/", "http://[fe80::1]/", "http://localhost./", "http://2130706433/")) {
            assertThatThrownBy(() -> policy.validate(url)).isInstanceOf(InvalidDecisionException.class);
        }
        assertThat(policy.validate("https://example.com/product?q=1")).isEqualTo("https://example.com/product?q=1");
        assertThatThrownBy(() -> policy.validate("http://localhost:8080/admin"))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> policy.validate("http://192.168.1.2/admin"))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> policy.validate("https://user:secret@example.com/private"))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> policy.validate("file:///etc/passwd"))
                .isInstanceOf(InvalidDecisionException.class);
    }

    static Stream<String> publicUrls() {
        return Stream.of(
                // scheme 대소문자는 URL 의미를 바꾸지 않는다.
                "http://example.com/",
                "HTTP://EXAMPLE.COM/",
                "HtTpS://Example.com/x",
                // 공개 이름의 끝 점과 punycode
                "https://example.com./product",
                "https://xn--bcher-kva.example/",
                // 기본 port를 명시한 공개 host(비표준 port 허용 여부는 아직 결정되지 않아 고정하지 않는다)
                "https://example.com:443/product",
                // 마지막 label이 숫자·0x 형식이 아니면 IPv4 표기로 보지 않는다.
                "http://0xdead.example.com/",
                "http://123.example.com/",
                // 사설 대역 경계 바로 밖의 공개 IPv4
                "http://8.8.8.8/",
                "http://1.0.0.0/",
                "http://9.255.255.255/",
                "http://11.0.0.1/",
                "http://126.255.255.255/",
                "http://128.0.0.1/",
                "http://169.253.255.255/",
                "http://172.15.255.255/",
                "http://172.32.0.1/",
                "http://192.167.255.255/",
                "http://192.169.0.1/",
                // fc00::/7, fe80::/10 경계 밖의 IPv6와 공개 IPv6
                "http://[2606:4700::1111]/",
                "http://[fbff::1]/",
                "http://[fe7f::1]/",
                "http://[fe00::1]/");
    }

    @ParameterizedTest
    @MethodSource("publicUrls")
    void acceptsPublicHttpTargetsAndReturnsTheUrlUnchanged(String url) {
        assertThat(policy.validate(url)).isEqualTo(url);
    }

    @Test
    void trimsOnlySurroundingWhitespaceAndKeepsPathEncoding() {
        assertThat(policy.validate("  https://example.com/a?b=1  ")).isEqualTo("https://example.com/a?b=1");
        assertThat(policy.validate("https://example.com/%2e%2e/")).isEqualTo("https://example.com/%2e%2e/");
    }

    static Stream<String> nonHttpOrMalformedUrls() {
        return Stream.of(
                "file:///etc/passwd",
                "FILE:///etc/passwd",
                "ftp://example.com/",
                "gopher://example.com/",
                "javascript:alert(1)",
                "data:text/html,hi",
                "jar:http://example.com/a.jar!/",
                "example.com/product",
                "//example.com/product",
                "http:/example.com",
                "http:example.com",
                "https://",
                "http:///path",
                // 공백·제어 문자·backslash
                "http://exa mple.com/",
                "http://example.com/a b",
                "http://example.com\n/",
                "http://example.com/\r\nX-Injected: 1",
                "http://example.com\t/",
                "http://127.0.0.1\u0000.example.com/",
                "http://example.com\\@127.0.0.1/",
                "http:\\\\127.0.0.1\\",
                // 비ASCII IDN과 전각 문자는 URI host로 해석되지 않아 거절된다.
                "http://bücher.example/",
                "http://ｌｏｃａｌｈｏｓｔ/");
    }

    @ParameterizedTest
    @MethodSource("nonHttpOrMalformedUrls")
    void rejectsNonHttpSchemesAndMalformedUrls(String url) {
        assertRejected(url);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t"})
    void rejectsMissingInput(String url) {
        assertRejected(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://user:pw@example.com/",
            "https://user@example.com/",
            "https://:pw@example.com/",
            "https://a@b@example.com/",
            "http://example.com@127.0.0.1/",
            "http://user%40example.com:pw@example.com/"})
    void rejectsCredentialsInAnyUserinfoForm(String url) {
        assertRejected(url);
    }

    @Test
    void fragmentContainingAtSignDoesNotHideALoopbackHost() {
        assertRejected("http://127.0.0.1#@example.com/");
        assertRejected("http://127.0.0.1/#@example.com");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost/",
            "http://LOCALHOST/",
            "http://LocalHost:80/",
            "http://localhost./",
            "http://localhost../",
            "http://foo.localhost/",
            "http://foo.localhost./",
            "http://FOO.LOCALHOST/",
            "http://printer.local/",
            "http://printer.LOCAL./"})
    void rejectsLocalHostNames(String url) {
        assertRejected(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // loopback 127.0.0.0/8
            "http://127.0.0.1/", "http://127.255.255.254/", "http://127.0.0.1:80/", "http://127.0.0.1./",
            // RFC 1918
            "http://10.0.0.1/", "http://10.255.255.255/",
            "http://172.16.0.1/", "http://172.20.1.1/", "http://172.31.255.255/",
            "http://192.168.0.1/", "http://192.168.255.255/",
            // link-local과 cloud metadata
            "http://169.254.0.1/", "http://169.254.169.254/latest/meta-data/", "http://169.254.255.255/",
            // 0.0.0.0/8
            "http://0.0.0.0/", "http://0.1.2.3/"})
    void rejectsPrivateAndLocalIpv4Literals(String url) {
        assertRejected(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // 10진수 정수, 축약 표기, 4자리 이상 octet
            "http://2130706433/", "http://017700000001/", "http://127.1/", "http://0177.1/", "http://0177.0.0.1/",
            "http://0127.0.0.1/", "http://127.0.0.01/", "http://127.000.000.001/", "http://172.016.0.1/",
            "http://172.16.0/", "http://1.2.3.4.5/", "http://999.1.1.1/", "http://0x7f.1/", "http://0x7f.0.0.1/",
            "http://1.0x7f.0.1/", "http://0xa.0.0.1/"})
    void rejectsAlternativeIpv4Notations(String url) {
        assertRejected(url);
    }

    /**
     * 브라우저·curl·Node URL parser는 0x 접두 label을 16진수, 0으로 시작하는 label을 8진수 IPv4로 해석한다.
     * 0x7f000001은 127.0.0.1, 012.0.0.1은 10.0.0.1이므로 private/local host 금지에 해당한다.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "http://0x7f000001/", "http://0X7F000001/", "http://0x7f000001./", "http://0x0a000001/",
            "http://012.0.0.1/", "http://010.0.0.1/", "http://0251.0376.0251.0376/"})
    void rejectsHexadecimalAndOctalIpv4ThatParsersReadAsPrivateAddresses(String url) {
        assertRejected(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://[::1]/", "http://[0:0:0:0:0:0:0:1]/", "http://[::]/", "http://[::1]:8080/",
            "http://[fc00::1]/", "http://[FC00::1]/", "http://[fd00::1]/", "http://[fdff:ffff::1]/",
            "http://[fe80::1]/", "http://[FE80::1]/", "http://[febf::1]/", "http://[fe80::1%25eth0]/",
            "http://[fec0::1]/", "http://[ff02::1]/",
            "http://[::ffff:127.0.0.1]/", "http://[::FFFF:7F00:1]/", "http://[0:0:0:0:0:ffff:127.0.0.1]/",
            "http://[::ffff:10.0.0.1]/", "http://[::ffff:192.168.0.1]/", "http://[::ffff:169.254.169.254]/",
            // 대괄호 없는 IPv6는 URI host가 아니다.
            "http://::1/"})
    void rejectsLocalPrivateAndMappedIpv6Literals(String url) {
        assertRejected(url);
    }

    @Test
    void rejectionMessageDoesNotEchoTheSubmittedUrl() {
        assertThatThrownBy(() -> policy.validate("http://user:secret-token@127.0.0.1/"))
                .isInstanceOfSatisfying(InvalidDecisionException.class, error -> {
                    assertThat(error.violations()).containsExactly("공개 HTTP(S) URL만 추가할 수 있습니다.");
                    assertThat(error.getMessage()).doesNotContain("secret-token");
                });
    }

    private void assertRejected(String url) {
        assertThatThrownBy(() -> policy.validate(url))
                .as("URL은 거절되어야 합니다: %s", url)
                .isInstanceOf(InvalidDecisionException.class);
    }
}
