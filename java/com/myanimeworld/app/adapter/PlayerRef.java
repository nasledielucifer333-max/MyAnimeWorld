package com.myanimeworld.app.adapter;

import java.util.ArrayList;
import java.util.List;

/** Результат player(ref, sid): сырые данные плеера источника + разобранные качеств/провайдеры. */
public class PlayerRef {
    public String source = "";
    public String ref = "";                // ref, переданный в player()
    public String sid = "";                // sid серии
    public boolean success = false;        // API-успех источника (false + message — не ошибка адаптера)
    public String message = "";
    public String player = "";             // тип плеера от источника
    public String rawData = "";            // сырой payload источника (verbatim)
    public List<QualityInfo> qualities = new ArrayList<QualityInfo>();
    public List<SourceTitleSnapshot.PlayerInfo> players = new ArrayList<SourceTitleSnapshot.PlayerInfo>();
    public List<SourceTitleSnapshot.EpisodeInfo> episodes = new ArrayList<SourceTitleSnapshot.EpisodeInfo>();

    /** Качество Direct HLS (label например "720p"). */
    public static class QualityInfo {
        public String label = "";
        public String url = "";

        public QualityInfo() {}

        public QualityInfo(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }
}
