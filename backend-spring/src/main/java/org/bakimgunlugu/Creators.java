package org.bakimgunlugu;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Kendi tip 1 diyabetini herkese açık anlatan yetişkinlerin herkese açık hesapları (contract/creators.json). */
@Component
class Creators {
    record Link(String kind, String url) {}

    /**
     * @param proof kişinin tip 1 diyabetli olduğunu kendisinin söylediği sayfa; istemciye gönderilmez
     * @param feed bloğun yayınladığı RSS akışı; yoksa yalnız bağlantı görünür
     */
    record Creator(String id, String name, String lang, List<String> topics, List<Link> links,
                   @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String proof,
                   @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String checkedOn,
                   @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String feed,
                   @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String youtubeChannel) {}

    private final List<Creator> all;

    Creators(JsonMapper json) throws IOException {
        try (var in = new ClassPathResource("creators.json").getInputStream()) {
            all = List.of(json.readValue(in, Creator[].class));
        }
    }

    List<Creator> all() {
        return all;
    }
}
