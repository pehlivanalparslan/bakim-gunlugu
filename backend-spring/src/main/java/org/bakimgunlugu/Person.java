package org.bakimgunlugu;

import static org.bakimgunlugu.Texts.tr;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * İsteği yapan kişi. Denetleyiciler bunu parametre olarak alır (PersonSetup). İzinler her istekte veritabanından okunur;
 * oturumda saklanmaz ki daraltma ve iptal ilk istekte geçerli olsun.
 */
record Person(String id, String name, Role role, Set<Permission> permissions, String until) {
    static final String OWNER = "owner";

    /** İstemciye verilen biçim; izinler hep aynı sıradadır. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record View(String id, String name, String roleName, boolean owner, List<Permission> permissions, String until) {}

    static Person owner(String name) {
        return new Person(OWNER, name, null, EnumSet.allOf(Permission.class), null);
    }

    boolean isOwner() {
        return OWNER.equals(id);
    }

    boolean may(Permission... needed) {
        return permissions.containsAll(List.of(needed));
    }

    void require(Permission needed, String message) {
        if (!may(needed)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    View view() {
        return new View(id, name, role == null ? tr("Günlük sahibi") : role.title, isOwner(), permissions.stream().sorted().toList(), until);
    }
}
