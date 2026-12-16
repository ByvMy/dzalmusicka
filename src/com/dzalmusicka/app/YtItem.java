package com.dzalmusicka.app;

public class YtItem {
    public final String videoId;
    public final String title;
    public final String author;
    public final String duration;

    public YtItem(String videoId, String title, String author, String duration) {
        this.videoId = videoId;
        this.title = title;
        this.author = author;
        this.duration = duration;
    }
}
