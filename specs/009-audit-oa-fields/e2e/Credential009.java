import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Source-file mode. Only the parent process receives the temporary fixture hash. */
class Credential009 {
    public static void main(String[] args) throws Exception {
        var password = System.in.readAllBytes();
        if (password.length != 36) throw new IllegalArgumentException("Expected an isolated fixture credential");
        System.out.print(new BCryptPasswordEncoder().encode(new String(password, java.nio.charset.StandardCharsets.US_ASCII)));
    }
}
