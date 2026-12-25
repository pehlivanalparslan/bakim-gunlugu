package org.bakimgunlugu;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/** Listedeki bir kişinin bloğunun kendi yayınladığı RSS akışı. */
class BlogPosts implements NewsSource {
    private static final int NEWEST = 5;

    private final NewsHttp http;
    private final Creators.Creator creator;

    BlogPosts(NewsHttp http, Creators.Creator creator) {
        this.http = http;
        this.creator = creator;
    }

    @Override
    public Kind kind() {
        return Kind.post;
    }

    @Override
    public List<Item> read() throws IOException, InterruptedException {
        return Feed.read(http.get(creator.feed())).stream()
                .map(e -> NewsSource.item(Kind.post, e.title(), e.url(), creator.name(), creator.lang(), e.at(), false)).flatMap(Optional::stream).limit(NEWEST).toList();
    }
}
