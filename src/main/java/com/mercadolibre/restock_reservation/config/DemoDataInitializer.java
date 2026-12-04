package com.mercadolibre.restock_reservation.config;

import com.mercadolibre.restock_reservation.shared.model.Categoria;
import com.mercadolibre.restock_reservation.shared.model.Producto;
import com.mercadolibre.restock_reservation.shared.model.RolUsuario;
import com.mercadolibre.restock_reservation.shared.model.Usuario;
import com.mercadolibre.restock_reservation.shared.repository.CategoriaRepository;
import com.mercadolibre.restock_reservation.shared.repository.ProductoRepository;
import com.mercadolibre.restock_reservation.shared.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * Datos mínimos para abrir demo.html y probar el flujo completo.
 *
 * Solo crea datos si la base está vacía. El comprador queda con id 1 y el
 * vendedor con id 2 en una base recién creada; los productos quedan sin stock
 * a propósito para demostrar la reserva en backorder y la asignación FIFO.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "demo.seed", havingValue = "true", matchIfMissing = true)
public class DemoDataInitializer implements CommandLineRunner {

    private final CategoriaRepository categoriaRepository;
    private final UsuarioRepository usuarioRepository;
    private final ProductoRepository productoRepository;

    @Override
    @Transactional
    public void run(String... args) {
        if (usuarioRepository.count() > 0 || productoRepository.count() > 0) {
            log.info("Datos demo ya existentes; no se crean de nuevo");
            return;
        }

        Categoria categoria = categoriaRepository.save(new Categoria("CALZADO"));

        Usuario comprador = usuarioRepository.save(new Usuario(
                "COMPRADOR DEMO", "comprador@demo.com", RolUsuario.COMPRADOR));
        Usuario vendedor = usuarioRepository.save(new Usuario(
                "VENDEDOR DEMO", "vendedor@demo.com", RolUsuario.VENDEDOR));

        Producto zapatillas = productoRepository.save(new Producto(
                vendedor.getId(), categoria.getId(),
                "ZAPATILLAS URBANAS EDICIÓN LIMITADA",
                new BigDecimal("100.00"), 50, 2));

        Producto gorra = productoRepository.save(new Producto(
                vendedor.getId(), categoria.getId(),
                "GORRA COLECCIÓN OFICIAL",
                new BigDecimal("50.00"), 50, 2));

        log.info("Datos demo listos. Comprador id={}, vendedor id={}, productos id={} y {}",
                comprador.getId(), vendedor.getId(), zapatillas.getId(), gorra.getId());
    }
}
