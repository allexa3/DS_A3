package ro.tuc.ds.ws.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Identity returned by the Authorization Service for a valid token. role = ADMIN | CLIENT. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AuthInfo(String userId, String username, String role) {

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}
