package com.example.animelist

import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

interface JikanApi {

    @GET("anime")
    suspend fun searchAnime(
        @Query("q") query: String,
        @Query("limit") limit: Int = 10,
        @Query("sfw") sfw: Boolean = true
    ): JikanListResponse<JikanAnime>

    @GET("manga")
    suspend fun searchManga(
        @Query("q") query: String,
        @Query("limit") limit: Int = 10,
        @Query("sfw") sfw: Boolean = true
    ): JikanListResponse<JikanManga>

    @GET("anime/{id}")
    suspend fun getAnime(@Path("id") malId: Int): JikanSingleResponse<JikanAnime>

    @GET("manga/{id}")
    suspend fun getManga(@Path("id") malId: Int): JikanSingleResponse<JikanManga>

    @GET("manga/{id}/pictures")
    suspend fun getMangaPictures(@Path("id") malId: Int): JikanListResponse<JikanPicture>

    @GET("manga/{id}/relations")
    suspend fun getMangaRelations(@Path("id") malId: Int): JikanListResponse<JikanRelation>

    @GET("anime/{id}/relations")
    suspend fun getAnimeRelations(@Path("id") malId: Int): JikanListResponse<JikanRelation>

    @GET("anime/{id}/pictures")
    suspend fun getAnimePictures(@Path("id") malId: Int): JikanListResponse<JikanPicture>

    @GET("anime/{id}/episodes")
    suspend fun getAnimeEpisodes(
        @Path("id") malId: Int,
        @Query("page") page: Int = 1
    ): JikanListResponse<JikanEpisodeListItem>

    @GET("anime/{id}/streaming")
    suspend fun getAnimeStreaming(@Path("id") malId: Int): JikanListResponse<JikanStreamingSite>
}
