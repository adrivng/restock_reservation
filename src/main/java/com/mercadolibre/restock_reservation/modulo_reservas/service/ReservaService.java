package com.mercadolibre.restock_reservation.modulo_reservas.service;

import com.mercadolibre.restock_reservation.config.ReservaProperties;
import com.mercadolibre.restock_reservation.infra.messaging.EventPublisher;
import com.mercadolibre.restock_reservation.modulo_catalogo.dto.ProductoDetalleResponse;
import com.mercadolibre.restock_reservation.modulo_catalogo.dto.UsuarioResponse;
import com.mercadolibre.restock_reservation.modulo_pagos.dto.PagoResponse;
import com.mercadolibre.restock_reservation.modulo_reservas.dto.CrearReservaRequest;
import com.mercadolibre.restock_reservation.modulo_reservas.dto.ReservaDetalleResponse;
import com.mercadolibre.restock_reservation.modulo_reservas.dto.ReservaResponse;
import com.mercadolibre.restock_reservation.shared.event.EventoRestock;
import com.mercadolibre.restock_reservation.shared.model.Categoria;
import com.mercadolibre.restock_reservation.shared.model.EstadoReserva;
import com.mercadolibre.restock_reservation.shared.model.Producto;
import com.mercadolibre.restock_reservation.shared.model.Reserva;
import com.mercadolibre.restock_reservation.shared.model.RolUsuario;
import com.mercadolibre.restock_reservation.shared.model.Usuario;
import com.mercadolibre.restock_reservation.shared.repository.CategoriaRepository;
import com.mercadolibre.restock_reservation.shared.repository.PagoRepository;
import com.mercadolibre.restock_reservation.shared.repository.ProductoRepository;
import com.mercadolibre.restock_reservation.shared.repository.ReservaRepository;
import com.mercadolibre.restock_reservation.shared.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;


@Service
@RequiredArgsConstructor
@Slf4j
public class ReservaService {

    private final ReservaRepository reservaRepository;
    private final UsuarioRepository usuarioRepository;
    private final ProductoRepository productoRepository;
    private final CategoriaRepository categoriaRepository;
    private final PagoRepository pagoRepository;
    private final EventPublisher eventPublisher;
    private final ReservaProperties reservaProperties;
    private final Clock clock;

    @Transactional
    public Reserva crearReserva(CrearReservaRequest request) {
        Usuario usuario = usuarioRepository.findById(request.getUsuarioId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Usuario no encontrado"));

        if (usuario.getRol() != RolUsuario.COMPRADOR) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Solo un comprador puede crear una reserva");
        }

        // El lock serializa el cálculo de cupo de las reservas concurrentes.
        Producto producto = productoRepository.findByIdForUpdate(request.getProductoId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Producto no encontrado"));

        // El límite de unidades es acumulado por comprador, no total del producto.
        long comprometidas = reservaRepository.sumCantidadComprometidaPorUsuario(
                producto.getId(), usuario.getId(), EstadoReserva.activos());

        if (comprometidas + request.getCantidad() > producto.getLimiteUnidades()) {
            long disponibles = Math.max(0, producto.getLimiteUnidades() - comprometidas);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ya tienes " + comprometidas + " unidades activas de este producto. "
                            + "Puedes reservar hasta " + disponibles + " más.");
        }

        Reserva reserva = Reserva.crear(
                producto.getId(),
                usuario.getId(),
                request.getCantidad(),
                producto.getPrecio(),
                producto.getMinutosParaPagar(),
                reservaProperties.getDiasEntrega(),
                reservaProperties.getDiasGracia(),
                clock.instant()
        );

        reservaRepository.save(reserva);

        eventPublisher.publicarDespuesDelCommit(
                EventoRestock.RESERVA_CREADA,
                EventoRestock.reservaCreada(reserva)
        );

        log.info("Reserva {} creada para el producto {} ({} unidades)",
                reserva.getId(), producto.getId(), reserva.getCantidadSolicitada());

        return reserva;
    }

    /**
     * Job 1: la reserva venció sin pagar. Se libera el cupo automáticamente
     * porque el estado deja de ser activo.
     */
    @Transactional
    public void expirar(Long reservaId) {
        Reserva reserva = buscarParaActualizar(reservaId);
        if (reserva.getEstado() != EstadoReserva.PENDIENTE_PAGO) {
            return;
        }

        reserva.expirar();
        reservaRepository.save(reserva);

        eventPublisher.publicarDespuesDelCommit(
                EventoRestock.RESERVA_EXPIRADA,
                EventoRestock.reservaExpirada(reserva)
        );

        log.info("Reserva {} expirada por falta de pago", reserva.getId());
    }

    /**
     * Job 2: se cumplieron los 7 días de entrega y hay que preguntarle al comprador.
     */
    @Transactional
    public void marcarEntregaVencida(Long reservaId) {
        Reserva reserva = buscarParaActualizar(reservaId);
        if (reserva.getEstado() != EstadoReserva.PAGADA
                && reserva.getEstado() != EstadoReserva.PARCIALMENTE_ASIGNADA) {
            return;
        }

        reserva.marcarPlazoVencido();
        reservaRepository.save(reserva);

        eventPublisher.publicarDespuesDelCommit(
                EventoRestock.PLAZO_ENTREGA_VENCIDO,
                EventoRestock.plazoEntregaVencido(reserva)
        );

        log.info("Reserva {} pasó a ESPERANDO_DECISION (plazo de entrega vencido)", reserva.getId());
    }

    /**
     * El comprador decide seguir esperando stock durante el período de gracia.
     */
    @Transactional
    public Reserva seguirEsperando(Long reservaId) {
        Reserva reserva = buscarParaActualizar(reservaId);

        if (reserva.getEstado() != EstadoReserva.ESPERANDO_DECISION) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La reserva no está esperando una decisión: " + reserva.getEstado());
        }

        reserva.seguirEsperando(reservaProperties.getDiasGracia(), clock.instant());
        return reservaRepository.save(reserva);
    }

    /**
     * El comprador cancela en cualquier estado que lo permita.
     * Se libera TODO lo asignado y se reembolsa TODO lo pagado.
     */
    @Transactional
    public Reserva cancelarPorUsuario(Long reservaId) {
        Reserva reserva = buscarParaActualizar(reservaId);

        if (!reserva.getEstado().admiteCancelacionUsuario()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "No se puede cancelar la reserva en estado " + reserva.getEstado());
        }

        reserva.cancelarPorUsuario();
        return ejecutarCancelacion(reserva);
    }

    /**
     * Job 3: se venció el período de gracia. Se cancela, se libera el stock
     * y se reembolsa para que otro comprador pueda recibirlo.
     */
    @Transactional
    public void cancelarPorDemora(Long reservaId) {
        Reserva reserva = buscarParaActualizar(reservaId);
        if (reserva.getEstado() != EstadoReserva.EN_GRACIA) {
            return;
        }

        reserva.cancelarPorDemora();
        ejecutarCancelacion(reserva);
    }

    @Transactional(readOnly = true)
    public Reserva obtener(Long reservaId) {
        return reservaRepository.findById(reservaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Reserva no encontrada"));
    }

    @Transactional(readOnly = true)
    public List<Reserva> listarPorUsuario(Long usuarioId) {
        return reservaRepository.findByUsuarioIdOrderByFechaCreacionDesc(usuarioId);
    }

    /**
     * Respuesta anidada: reserva + comprador + producto (categoría y vendedor) + pagos.
     */
    @Transactional(readOnly = true)
    public ReservaDetalleResponse obtenerDetalle(Long reservaId) {
        Reserva reserva = obtener(reservaId);

        Usuario usuario = usuarioRepository.findById(reserva.getUsuarioId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Usuario no encontrado"));

        Producto producto = productoRepository.findById(reserva.getProductoId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Producto no encontrado"));

        Categoria categoria = producto.getCategoriaId() == null ? null
                : categoriaRepository.findById(producto.getCategoriaId()).orElse(null);

        Usuario vendedor = usuarioRepository.findById(producto.getVendedorId()).orElse(null);

        List<PagoResponse> pagos = pagoRepository
                .findByReservaIdOrderByFechaCreacionAsc(reservaId)
                .stream()
                .map(PagoResponse::from)
                .toList();

        ReservaDetalleResponse detalle = new ReservaDetalleResponse();
        detalle.setReserva(ReservaResponse.from(reserva));
        detalle.setUsuario(UsuarioResponse.from(usuario));
        detalle.setProducto(ProductoDetalleResponse.from(producto, categoria, vendedor));
        detalle.setPagos(pagos);
        return detalle;
    }

    /**
     * Compensación común: liberar lo asignado, avisar para reasignar y reembolsar.
     */
    private Reserva ejecutarCancelacion(Reserva reserva) {
        int liberadas = reserva.liberarAsignadas();
        BigDecimal montoReembolso = reserva.getMontoPagado();

        reservaRepository.save(reserva);

        if (liberadas > 0) {
            productoRepository.liberarStock(reserva.getProductoId(), liberadas);
            eventPublisher.publicarDespuesDelCommit(
                    EventoRestock.STOCK_LIBERADO,
                    EventoRestock.stockLiberado(reserva.getProductoId(), liberadas)
            );
        }

        eventPublisher.publicarDespuesDelCommit(
                EventoRestock.RESERVA_CANCELADA,
                EventoRestock.reservaCancelada(reserva)
        );

        if (montoReembolso.signum() > 0) {
            eventPublisher.publicarDespuesDelCommit(
                    EventoRestock.REEMBOLSO_SOLICITADO,
                    EventoRestock.reembolsoSolicitado(
                            reserva,
                            montoReembolso,
                            "reembolso-" + reserva.getId()
                    )
            );
        }

        log.info("Reserva {} cancelada. Unidades liberadas: {}. Reembolso: {}",
                reserva.getId(), liberadas, montoReembolso);

        return reserva;
    }

    private Reserva buscarParaActualizar(Long reservaId) {
        return reservaRepository.findByIdForUpdate(reservaId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Reserva no encontrada"));
    }
}
