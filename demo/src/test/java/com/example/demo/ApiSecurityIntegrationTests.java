package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import com.example.demo.model.AppUser;
import com.example.demo.repo.appUserRepo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class ApiSecurityIntegrationTests {

    private static final String PRODUCTO_JSON = """
            {"nombre":"Proteína de fresa","descripcion":"2.2 kg","lote":"123456",
             "precioUnitario":1500.5,"fechaCaducidad":"2026-05-04"}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    appUserRepo users;

    @Autowired
    JwtDecoder jwtDecoder;

    private String uniqueName(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private void register(String username, String password) throws Exception {
        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated());
    }

    private String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("accessToken").asText();
    }

    private String userToken() throws Exception {
        String username = uniqueName("user");
        register(username, "clave-local-segura-123");
        return login(username, "clave-local-segura-123");
    }

    private String adminToken() throws Exception {
        String username = uniqueName("admin");
        register(username, "clave-local-segura-123");
        AppUser account = users.findByUsername(username).orElseThrow();
        account.setRole("ADMIN");
        users.save(account);
        return login(username, "clave-local-segura-123");
    }

    private String crearProducto(String adminToken) throws Exception {
        String body = mvc.perform(post("/producto")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PRODUCTO_JSON))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("id").asText();
    }

    @Test
    void todosLosGetSonPublicos() throws Exception {
        String id = crearProducto(adminToken());
        String[] colecciones = {"/productos", "/comentarios", "/categorias", "/imagenes",
                "/comentarios/" + id, "/categoria/producto/" + id, "/imagenes/producto/" + id};
        for (String url : colecciones) {
            mvc.perform(get(url)).andExpect(status().isOk());
        }
        mvc.perform(get("/producto/" + id)).andExpect(status().isOk());
        String[] inexistentes = {"/producto/no-existe", "/comentario/no-existe",
                "/categoria/no-existe", "/imagen/no-existe"};
        for (String url : inexistentes) {
            mvc.perform(get(url)).andExpect(status().isNotFound());
        }
    }

    @Test
    void escrituraSinTokenResponde401() throws Exception {
        mvc.perform(post("/producto")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PRODUCTO_JSON))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userNoPuedeEscribirProductosNiCategorias() throws Exception {
        String token = userToken();
        mvc.perform(post("/producto")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(PRODUCTO_JSON))
                .andExpect(status().isForbidden());
        mvc.perform(post("/categoria")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Suplementos\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void userPuedeEscribirComentariosEImagenes() throws Exception {
        String productId = crearProducto(adminToken());
        String token = userToken();
        mvc.perform(post("/comentario/" + productId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ana\",\"comentario_corto\":\"Muy bueno\",\"estrellas\":5}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/imagen/" + productId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/a.png\",\"prioridad\":1,\"responsiva\":true}"))
                .andExpect(status().isCreated());
    }

    @Test
    void registroSiempreCreaRolUser() throws Exception {
        String username = uniqueName("rol");
        mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username
                                + "\",\"password\":\"clave-local-segura-123\",\"role\":\"ADMIN\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"));
        assertThat(users.findByUsername(username).orElseThrow().getRole()).isEqualTo("USER");
    }

    @Test
    void loginEmiteJwtValidoYCredencialesInvalidasResponden401() throws Exception {
        String username = uniqueName("login");
        register(username, "clave-local-segura-123");
        String token = login(username, "clave-local-segura-123");
        assertThat(jwtDecoder.decode(token).getSubject()).isEqualTo(username);
        assertThat(jwtDecoder.decode(token).getClaimAsStringList("roles")).containsExactly("USER");

        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"incorrecta-123\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void dtoInvalidoResponde400() throws Exception {
        mvc.perform(post("/producto")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"\",\"precioUnitario\":-1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void patchModificaSoloLosCamposEnviados() throws Exception {
        String admin = adminToken();
        String id = crearProducto(admin);
        mvc.perform(patch("/producto/" + id)
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Nuevo nombre\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombre").value("Nuevo nombre"))
                .andExpect(jsonPath("$.descripcion").value("2.2 kg"))
                .andExpect(jsonPath("$.lote").value("123456"));
    }

    @Test
    void openApiPublicaEsquemaBearerJwt() throws Exception {
        String body = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode scheme = mapper.readTree(body).at("/components/securitySchemes/bearerAuth");
        assertThat(scheme.get("scheme").asText()).isEqualTo("bearer");
        assertThat(scheme.get("bearerFormat").asText()).isEqualTo("JWT");
    }
}
