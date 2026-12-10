package com.co.jarvis.service.impl;

import java.time.ZoneId;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.co.jarvis.util.exception.FieldsException;
import com.co.jarvis.service.SupplierPaymentService;
import com.co.jarvis.service.PurchasePaymentService;
import com.co.jarvis.enums.EPaymentType;
import com.co.jarvis.entity.SupplierPayment;
import com.co.jarvis.dto.PaymentAllocationDto;
import com.co.jarvis.dto.SupplierPaymentDto;
import com.co.jarvis.dto.BulkLastCostItem;
import com.co.jarvis.dto.CostSource;
import com.co.jarvis.dto.PagedResponse;
import com.co.jarvis.dto.PurchaseFilterDto;
import com.co.jarvis.dto.CostHistoryEntry;
import com.co.jarvis.dto.PurchaseInvoiceDto;
import com.co.jarvis.dto.PurchaseInvoiceItemDto;
import com.co.jarvis.dto.PurchaseLastCostInfo;
import com.co.jarvis.entity.Presentation;
import com.co.jarvis.entity.Product;
import com.co.jarvis.entity.PurchaseInvoice;
import com.co.jarvis.entity.PurchaseInvoiceItem;
import com.co.jarvis.enums.ESale;
import com.co.jarvis.enums.EPurchaseInvoiceStatus;
import com.co.jarvis.repository.ProductRepository;
import com.co.jarvis.repository.PurchaseInvoiceRepository;
import com.co.jarvis.service.PurchaseInvoiceService;
import com.co.jarvis.util.exception.ResourceNotFoundException;
import com.co.jarvis.util.exception.SaveRecordException;
import com.co.jarvis.util.exception.DeleteRecordException;
import com.co.jarvis.util.mappers.GenericMapper;
import com.co.jarvis.util.mensajes.MessageConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationOperation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Criteria;
import org.bson.types.Decimal128;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.co.jarvis.entity.Supplier;
import com.co.jarvis.entity.SupplierRef;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Slf4j
public class PurchaseInvoiceServiceImpl implements PurchaseInvoiceService {

    @Autowired
    private PurchaseInvoiceRepository purchaseInvoiceRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private PurchasePaymentService purchasePaymentService;

    @Autowired
    private SupplierPaymentService supplierPaymentService;

    GenericMapper<PurchaseInvoice, PurchaseInvoiceDto> mapper = 
        new GenericMapper<>(PurchaseInvoice.class, PurchaseInvoiceDto.class);

    GenericMapper<PurchaseInvoiceItem, PurchaseInvoiceItemDto> itemMapper = 
        new GenericMapper<>(PurchaseInvoiceItem.class, PurchaseInvoiceItemDto.class);

    @Override
    public List<PurchaseInvoiceDto> list(PurchaseFilterDto filter) {
        log.info("PurchaseInvoiceServiceImpl -> list");
        try {
            List<PurchaseInvoice> invoices;

            if (filter == null) {
                invoices = purchaseInvoiceRepository.findAll();
            } else if (filter.getDateFrom() != null && filter.getDateTo() != null) {
                invoices = purchaseInvoiceRepository.findByDateBetween(
                    filter.getDateFrom(), 
                    filter.getDateTo()
                );
            } else if (filter.getSupplier() != null && filter.getSupplier().getId() != null) {
                invoices = purchaseInvoiceRepository.findBySupplierId(filter.getSupplier().getId());
            } else if (filter.getInvoiceNumber() != null) {
                PurchaseInvoice invoice = purchaseInvoiceRepository.findByInvoiceNumber(
                    filter.getInvoiceNumber()
                );
                invoices = invoice != null ? List.of(invoice) : List.of();
            } else {
                invoices = purchaseInvoiceRepository.findAll();
            }

            return invoices.stream()
                .map(mapper::mapToDto)
                .collect(Collectors.toList());
        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> list -> ERROR: {}", e.getMessage());
            throw new SaveRecordException("Error al listar facturas de compra");
        }
    }

    @Override
    public PagedResponse<PurchaseInvoiceDto> listPaged(PurchaseFilterDto filter, Pageable pageable) {
        log.info("PurchaseInvoiceServiceImpl -> listPaged: page={}, size={}", pageable.getPageNumber(), pageable.getPageSize());
        try {
            Query query = buildFilterQuery(filter);

            // Contar total sin paginación
            long total = mongoTemplate.count(Query.of(query).limit(-1).skip(-1), PurchaseInvoice.class);

            // Aplicar paginación y orden por fecha de ingreso descendente
            query.with(pageable);
            if (!pageable.getSort().isSorted()) {
                query.with(Sort.by(Sort.Direction.DESC, "created_at"));
            }

            List<PurchaseInvoice> invoices = mongoTemplate.find(query, PurchaseInvoice.class);

            List<PurchaseInvoiceDto> dtos = invoices.stream()
                    .map(mapper::mapToDto)
                    .collect(Collectors.toList());

            Page<PurchaseInvoiceDto> page = new PageImpl<>(dtos, pageable, total);
            return PagedResponse.of(page);

        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> listPaged -> ERROR: {}", e.getMessage());
            throw new SaveRecordException("Error al listar facturas de compra");
        }
    }

    /**
     * Construye el Query de MongoDB aplicando los filtros del DTO.
     */
    private Query buildFilterQuery(PurchaseFilterDto filter) {
        Query query = new Query();
        if (filter == null) return query;

        List<Criteria> criteria = new ArrayList<>();

        // Filtro por fecha de ingreso (created_at)
        if (filter.getCreatedAtFrom() != null || filter.getCreatedAtTo() != null) {
            Criteria dateCriteria = Criteria.where("created_at");
            if (filter.getCreatedAtFrom() != null) {
                dateCriteria = dateCriteria.gte(filter.getCreatedAtFrom().atStartOfDay().atOffset(ZoneOffset.UTC));
            }
            if (filter.getCreatedAtTo() != null) {
                dateCriteria = dateCriteria.lte(filter.getCreatedAtTo().atTime(23, 59, 59).atOffset(ZoneOffset.UTC));
            }
            criteria.add(dateCriteria);
        }

        // Filtro por proveedor
        if (filter.getSupplier() != null && filter.getSupplier().getId() != null) {
            criteria.add(Criteria.where("supplier.id").is(filter.getSupplier().getId()));
        }

        // Filtro por código de barras de presentación en ítems
        if (filter.getProductBarcode() != null && !filter.getProductBarcode().isBlank()) {
            criteria.add(Criteria.where("items.presentationBarcode").is(filter.getProductBarcode()));
        }

        // Filtro por número de factura
        if (filter.getInvoiceNumber() != null && !filter.getInvoiceNumber().isBlank()) {
            criteria.add(Criteria.where("invoice_number").regex(filter.getInvoiceNumber(), "i"));
        }

        if (!criteria.isEmpty()) {
            query.addCriteria(new Criteria().andOperator(criteria.toArray(new Criteria[0])));
        }

        return query;
    }

    @Override
    public PurchaseInvoiceDto findById(String id) {
        log.info("PurchaseInvoiceServiceImpl -> findById: {}", id);
        Optional<PurchaseInvoice> invoice = purchaseInvoiceRepository.findById(id);
        return invoice.map(mapper::mapToDto).orElse(null);
    }

    @Override
    @Transactional
    public PurchaseInvoiceDto create(PurchaseInvoiceDto dto) {
        log.info("PurchaseInvoiceServiceImpl -> create");
        try {
            // Validaciones básicas
            validatePurchaseInvoice(dto);

            // Pago de la factura (solo entrada): se separa antes de mapear la entidad
            SupplierPaymentDto newPayment = dto.getNewPayment();
            List<String> advanceIds = dto.getAdvancePaymentIds() != null ? dto.getAdvancePaymentIds() : List.of();
            dto.setNewPayment(null);
            dto.setAdvancePaymentIds(null);

            // Mapear DTO a entidad
            PurchaseInvoice invoice = mapper.mapToEntity(dto);

            // Calcular vatAmount, distribuir flete y calcular unitTotalCost para cada item
            calculateItemCosts(invoice);

            // Configurar valores por defecto
            invoice.setStatus(EPurchaseInvoiceStatus.CREATED);
            invoice.setPaymentStatus("PENDIENTE");
            invoice.setTotalPaid(java.math.BigDecimal.ZERO);
            if (invoice.getLinkedPayments() == null) {
                invoice.setLinkedPayments(new java.util.ArrayList<>());
            }
            invoice.setCreatedAt(OffsetDateTime.now());
            invoice.setUpdatedAt(OffsetDateTime.now());

            // Calcular total si no viene
            if (invoice.getTotalAmount() == null) {
                invoice.setTotalAmount(calculateTotal(invoice.getItems()));
            }

            // Validar el pago antes de guardar nada
            validateInvoicePayment(invoice, newPayment, advanceIds);

            // Guardar factura de compra
            invoice = purchaseInvoiceRepository.save(invoice);

            // Actualizar stock de productos
            updateStockForCreation(invoice.getItems());

            // Aplicar anticipos y registrar el pago nuevo
            invoice = registerInvoicePayment(invoice, newPayment, advanceIds);

            log.info("PurchaseInvoiceServiceImpl -> create -> Factura creada con ID: {}, pago: {}",
                    invoice.getId(), invoice.getPaymentStatus());
            return mapper.mapToDto(invoice);

        } catch (ResponseStatusException | FieldsException e) {
            log.error("PurchaseInvoiceServiceImpl -> create -> ERROR: {}", e.getMessage());
            throw e;
        } catch (ResourceNotFoundException e) {
            log.error("PurchaseInvoiceServiceImpl -> create -> ERROR: {}", e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> create -> ERROR: {}", e.getMessage());
            throw new SaveRecordException("Error al crear factura de compra: " + e.getMessage());
        }
    }

    @Override
    @Transactional
    public PurchaseInvoiceDto update(String id, PurchaseInvoiceDto dto) {
        log.info("PurchaseInvoiceServiceImpl -> update: {}", id);
        try {
            // Obtener factura original
            PurchaseInvoice originalInvoice = purchaseInvoiceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(MessageConstants.RESOURCE_NOT_FOUND));

            // Validaciones básicas
            validatePurchaseInvoice(dto);

            // Ajustar stock según diferencias entre original y nueva versión
            adjustStockForUpdate(originalInvoice.getItems(), dto.getItems());

            // Mapear DTO a entidad
            PurchaseInvoice updatedInvoice = mapper.mapToEntity(dto);

            // Calcular vatAmount, distribuir flete y calcular unitTotalCost para cada item
            calculateItemCosts(updatedInvoice);

            updatedInvoice.setId(id);
            updatedInvoice.setCreatedAt(originalInvoice.getCreatedAt());
            updatedInvoice.setUpdatedAt(OffsetDateTime.now());

            // Calcular total si no viene
            if (updatedInvoice.getTotalAmount() == null) {
                updatedInvoice.setTotalAmount(calculateTotal(updatedInvoice.getItems()));
            }

            // Los pagos vinculados no se editan desde aquí: conservarlos y recalcular el estado
            updatedInvoice.setLinkedPayments(originalInvoice.getLinkedPayments());
            updatedInvoice.setLegacyPaidAmount(originalInvoice.getLegacyPaidAmount());
            updatedInvoice.setCorrections(originalInvoice.getCorrections());
            purchasePaymentService.refreshPaymentStatus(updatedInvoice);

            // Guardar factura actualizada
            updatedInvoice = purchaseInvoiceRepository.save(updatedInvoice);

            log.info("PurchaseInvoiceServiceImpl -> update -> Factura actualizada con ID: {}", id);
            return mapper.mapToDto(updatedInvoice);

        } catch (ResourceNotFoundException e) {
            log.error("PurchaseInvoiceServiceImpl -> update -> ERROR: {}", e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> update -> ERROR: {}", e.getMessage());
            throw new SaveRecordException("Error al actualizar factura de compra: " + e.getMessage());
        }
    }

    @Override
    public void deleteById(String id) {
        log.info("PurchaseInvoiceServiceImpl -> deleteById: {}", id);
        try {
            purchaseInvoiceRepository.deleteById(id);
        } catch (EmptyResultDataAccessException e) {
            log.error("PurchaseInvoiceServiceImpl -> deleteById -> ERROR: {}", e.getMessage());
            throw new ResourceNotFoundException(MessageConstants.RESOURCE_NOT_FOUND);
        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> deleteById -> ERROR: {}", e.getMessage());
            throw new DeleteRecordException(MessageConstants.DELETE_RECORD_ERROR);
        }
    }

    @Override
    @Transactional
    public PurchaseInvoiceDto addItems(String id, List<PurchaseInvoiceItemDto> newItems) {
        log.info("PurchaseInvoiceServiceImpl -> addItems: {}", id);
        try {
            // Buscar la factura por ID
            PurchaseInvoice invoice = purchaseInvoiceRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Factura no encontrada"));

            // Validar que se proporcionaron items
            if (newItems == null || newItems.isEmpty()) {
                throw new SaveRecordException("Debe proporcionar al menos un item");
            }

            // Validar cada item nuevo
            for (PurchaseInvoiceItemDto item : newItems) {
                if (item.getProductId() == null && item.getProductCode() == null) {
                    throw new SaveRecordException("Cada item debe tener productId o productCode");
                }
                if (item.getQuantity() == null || item.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new SaveRecordException("La cantidad debe ser mayor a cero");
                }
                if (item.getUnitCost() == null || item.getUnitCost().compareTo(BigDecimal.ZERO) < 0) {
                    throw new SaveRecordException("El costo unitario no puede ser negativo");
                }
            }

            // Convertir DTOs a entidades y agregar a la factura
            List<PurchaseInvoiceItem> newItemEntities = newItems.stream()
                .map(itemMapper::mapToEntity)
                .collect(Collectors.toList());

            // Agregar nuevos items al array de items existente
            invoice.getItems().addAll(newItemEntities);

            // Recalcular vatAmount, distribuir flete y calcular unitTotalCost para TODOS los items
            calculateItemCosts(invoice);

            // Recalcular totales de la factura y su estado de pago (el total cambió)
            recalculateInvoiceTotals(invoice);
            purchasePaymentService.refreshPaymentStatus(invoice);
            invoice.setUpdatedAt(OffsetDateTime.now());

            // Guardar la factura actualizada
            invoice = purchaseInvoiceRepository.save(invoice);

            // Actualizar stock de productos para los nuevos items
            updateStockForCreation(newItemEntities);

            log.info("PurchaseInvoiceServiceImpl -> addItems -> {} items agregados a factura {}", 
                newItems.size(), id);
            return mapper.mapToDto(invoice);

        } catch (ResourceNotFoundException e) {
            log.error("PurchaseInvoiceServiceImpl -> addItems -> ERROR: {}", e.getMessage());
            throw e;
        } catch (SaveRecordException e) {
            log.error("PurchaseInvoiceServiceImpl -> addItems -> ERROR: {}", e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("PurchaseInvoiceServiceImpl -> addItems -> ERROR: {}", e.getMessage());
            throw new SaveRecordException("Error al agregar items a la factura: " + e.getMessage());
        }
    }

    /**
     * Valida el pago de una factura nueva: anticipos disponibles del proveedor y pago nuevo.
     * Una factura de contado debe quedar pagada completamente.
     */
    private void validateInvoicePayment(PurchaseInvoice invoice, SupplierPaymentDto newPayment, List<String> advanceIds) {
        String supplierId = invoice.getSupplier() != null ? invoice.getSupplier().getId() : null;
        BigDecimal total = invoice.getTotalAmount() != null ? invoice.getTotalAmount() : BigDecimal.ZERO;

        BigDecimal advanceTotal = BigDecimal.ZERO;
        if (!advanceIds.isEmpty()) {
            Map<String, SupplierPayment> available = purchasePaymentService.findUnlinkedBySupplier(supplierId).stream()
                    .collect(Collectors.toMap(SupplierPayment::getId, p -> p));
            for (String advanceId : advanceIds) {
                SupplierPayment advance = available.get(advanceId);
                if (advance == null) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "El anticipo seleccionado ya no está disponible para este proveedor");
                }
                advanceTotal = advanceTotal.add(advance.getRemainingAmount() != null
                        ? advance.getRemainingAmount() : advance.getAmount());
            }
        }

        BigDecimal newAmount = BigDecimal.ZERO;
        if (newPayment != null) {
            newPayment.setSupplierId(supplierId);
            newPayment.setSupplierName(invoice.getSupplier().getName());
            if (newPayment.getPaymentDate() == null) {
                newPayment.setPaymentDate(LocalDate.now(ZoneId.of("America/Bogota")));
            }
            supplierPaymentService.validatePayment(newPayment);
            newAmount = newPayment.getAmount();
        }

        if (invoice.getPaymentType() == EPaymentType.CONTADO) {
            BigDecimal missing = total.subtract(advanceTotal).subtract(newAmount);
            if (missing.compareTo(BigDecimal.ONE) > 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "La factura de contado debe quedar pagada. Falta registrar $" + missing.toPlainString());
            }
        }
    }

    /**
     * Aplica los anticipos (más antiguos primero) y registra el pago nuevo aplicado a la factura.
     * Lo que exceda el saldo de la factura queda como anticipo del proveedor.
     */
    private PurchaseInvoice registerInvoicePayment(PurchaseInvoice invoice, SupplierPaymentDto newPayment,
                                                   List<String> advanceIds) throws java.io.IOException {
        if (!advanceIds.isEmpty()) {
            purchasePaymentService.linkPayments(invoice.getId(), advanceIds, null);
        }
        if (newPayment != null) {
            PurchaseInvoice current = purchaseInvoiceRepository.findById(invoice.getId()).orElse(invoice);
            BigDecimal balance = current.getTotalAmount().subtract(
                    current.getTotalPaid() != null ? current.getTotalPaid() : BigDecimal.ZERO);
            BigDecimal toApply = newPayment.getAmount().min(balance);
            if (toApply.compareTo(BigDecimal.ZERO) > 0) {
                newPayment.setAllocations(List.of(PaymentAllocationDto.builder()
                        .purchaseId(invoice.getId())
                        .amount(toApply)
                        .build()));
            }
            if (newPayment.getNotes() == null || newPayment.getNotes().isBlank()) {
                newPayment.setNotes("Pago factura de compra " + invoice.getInvoiceNumber());
            }
            supplierPaymentService.create(newPayment, null);
        }
        if (advanceIds.isEmpty() && newPayment == null) {
            return invoice;
        }
        return purchaseInvoiceRepository.findById(invoice.getId()).orElse(invoice);
    }

    /**
     * Valida los datos básicos de una factura de compra
     */
    private void validatePurchaseInvoice(PurchaseInvoiceDto dto) {
        if (dto.getItems() == null || dto.getItems().isEmpty()) {
            throw new SaveRecordException("La factura de compra debe tener al menos un item");
        }

        for (PurchaseInvoiceItemDto item : dto.getItems()) {
            if (item.getProductId() == null && item.getProductCode() == null) {
                throw new SaveRecordException("Cada item debe tener productId o productCode");
            }
            if (item.getQuantity() == null || item.getQuantity().compareTo(BigDecimal.ZERO) <= 0) {
                throw new SaveRecordException("La cantidad debe ser mayor a cero");
            }
            if (item.getUnitCost() == null || item.getUnitCost().compareTo(BigDecimal.ZERO) < 0) {
                throw new SaveRecordException("El costo unitario no puede ser negativo");
            }
        }
    }

    /**
     * Calcula el total de la factura: subtotal + totalVat + freightCost.
     * subtotal = Σ(unitCost × quantity) sin IVA ni flete.
     * totalVat = Σ vatAmount de los ítems.
     * freightCost = Σ freightAmount de los ítems con applyFreight=true.
     */
    private BigDecimal calculateTotal(List<PurchaseInvoiceItem> items) {
        if (items == null || items.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal subtotal = items.stream()
            .map(item -> item.getUnitCost() != null && item.getQuantity() != null
                ? item.getUnitCost().multiply(item.getQuantity())
                : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalVat = items.stream()
            .map(item -> item.getVatAmount() != null ? item.getVatAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal freightCost = items.stream()
            .filter(item -> Boolean.TRUE.equals(item.getApplyFreight()))
            .map(item -> item.getFreightAmount() != null ? item.getFreightAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        return subtotal.add(totalVat).add(freightCost);
    }

    /**
     * Recalcula y actualiza subtotal, totalVat y freightCost en la entidad factura
     * a partir de sus ítems.
     */
    private void recalculateInvoiceTotals(PurchaseInvoice invoice) {
        List<PurchaseInvoiceItem> items = invoice.getItems();
        if (items == null || items.isEmpty()) {
            invoice.setSubtotal(BigDecimal.ZERO);
            invoice.setTotalVat(BigDecimal.ZERO);
            invoice.setFreightCost(BigDecimal.ZERO);
            invoice.setTotalAmount(BigDecimal.ZERO);
            return;
        }

        BigDecimal subtotal = items.stream()
            .map(item -> item.getUnitCost() != null && item.getQuantity() != null
                ? item.getUnitCost().multiply(item.getQuantity())
                : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal totalVat = items.stream()
            .map(item -> item.getVatAmount() != null ? item.getVatAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal freightCost = items.stream()
            .filter(item -> Boolean.TRUE.equals(item.getApplyFreight()))
            .map(item -> item.getFreightAmount() != null ? item.getFreightAmount() : BigDecimal.ZERO)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        invoice.setSubtotal(subtotal);
        invoice.setTotalVat(totalVat);
        invoice.setFreightCost(freightCost);
        invoice.setTotalAmount(subtotal.add(totalVat).add(freightCost));
    }

    /**
     * Actualiza el stock de productos al crear una factura de compra.
     * Incrementa el stock sumando la cantidad comprada de cada item.
     * Si el producto tiene tipo de venta diferente a UNIT, multiplica la cantidad por el fixedAmount de la presentación.
     */
    private void updateStockForCreation(List<PurchaseInvoiceItem> items) {
        log.info("PurchaseInvoiceServiceImpl -> updateStockForCreation");
        
        if (items == null || items.isEmpty()) {
            log.warn("No se proporcionaron items para actualizar el stock");
            throw new SaveRecordException("No se proporcionaron items para actualizar el stock");
        }

        for (PurchaseInvoiceItem item : items) {
            Product product = findProductByItem(item);
            
            if (product == null) {
                log.warn("Producto no encontrado para item: {}", item.getProductId());
                throw new ResourceNotFoundException(
                    "Producto no encontrado: " + 
                    (item.getProductCode() != null ? item.getProductCode() : item.getProductId())
                );
            }

            // Obtener stock actual antes de incrementar
            BigDecimal stockAntes = product.getStock() != null ? product.getStock().getQuantity() : BigDecimal.ZERO;
            log.info("Stock ANTES para producto {}: {}", product.getProductCode(), stockAntes);

            // Calcular cantidad real de stock a incrementar
            BigDecimal stockQuantity = calculateStockQuantity(product, item);

            // Incrementar stock
            product.increaseStock(stockQuantity);
            product.updatePresentationCost(item.getPresentationBarcode(), item.getUnitCost());
            
            // Obtener stock después de incrementar
            BigDecimal stockDespues = product.getStock().getQuantity();
            log.info("Stock DESPUÉS para producto {}: {} (incrementó: {})", 
                product.getProductCode(), stockDespues, stockQuantity);
            
            productRepository.save(product);
            
            log.info("Stock incrementado para producto {}: +{} (cantidad ingresada: {}, stock final: {})", 
                product.getProductCode(), stockQuantity, item.getQuantity(), stockDespues);
        }
    }

    /**
     * Calcula la cantidad real de stock basada en el tipo de venta del producto.
     * Si el tipo de venta es diferente a UNIT, multiplica la cantidad por el fixedAmount de la presentación.
     * Ejemplo: 20 bultos x 40 kg (fixedAmount) = 800 kg de stock.
     */
    private BigDecimal calculateStockQuantity(Product product, PurchaseInvoiceItem item) {
        BigDecimal quantity = item.getQuantity();
        
        log.info("calculateStockQuantity -> Producto: {}, SaleType: {}, Cantidad ingresada: {}",
            product.getProductCode(), product.getSaleType(), quantity);
        
        // Si el tipo de venta es UNIT o null, retornar la cantidad directamente
        if (product.getSaleType() == null || product.getSaleType() == ESale.UNIT) {
            log.info("Producto {} con tipo de venta UNIT o null, usando cantidad directa: {}",
                product.getProductCode(), quantity);
            return quantity;
        }
        
        // Para otros tipos de venta (WEIGHT, VOLUME, etc.), buscar el fixedAmount de la presentación
        BigDecimal fixedAmount = findFixedAmountForItem(product, item);
        
        log.info("Producto {} -> fixedAmount encontrado: {}", product.getProductCode(), fixedAmount);
        
        if (fixedAmount != null && fixedAmount.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal realQuantity = quantity.multiply(fixedAmount);
            log.info("Producto {} con tipo de venta {}: {} unidades x {} (fixedAmount) = {} stock real",
                product.getProductCode(), product.getSaleType(), quantity, fixedAmount, realQuantity);
            return realQuantity;
        }
        
        // Si no hay fixedAmount, retornar la cantidad original
        log.warn("Producto {} sin fixedAmount definido, usando cantidad directa: {}", 
            product.getProductCode(), quantity);
        return quantity;
    }

    /**
     * Busca el fixedAmount de la presentación correspondiente al item.
     * Primero busca por presentationBarcode, luego por la primera presentación con fixedAmount definido.
     */
    private BigDecimal findFixedAmountForItem(Product product, PurchaseInvoiceItem item) {
        if (product.getPresentations() == null || product.getPresentations().isEmpty()) {
            log.info("findFixedAmountForItem -> Producto {} sin presentaciones", product.getProductCode());
            return null;
        }
        
        log.info("findFixedAmountForItem -> Producto {} tiene {} presentaciones, presentationBarcode del item: {}",
            product.getProductCode(), product.getPresentations().size(), item.getPresentationBarcode());
        
        // Si se especificó un barcode de presentación, buscar esa presentación específica
        if (item.getPresentationBarcode() != null) {
            for (Presentation presentation : product.getPresentations()) {
                log.info("findFixedAmountForItem -> Comparando barcode: {} con {}, fixedAmount: {}",
                    item.getPresentationBarcode(), presentation.getBarcode(), presentation.getFixedAmount());
                if (item.getPresentationBarcode().equals(presentation.getBarcode())) {
                    // Usar fixedAmount si existe, independientemente de isFixedAmount
                    if (presentation.getFixedAmount() != null && presentation.getFixedAmount().compareTo(BigDecimal.ZERO) > 0) {
                        log.info("findFixedAmountForItem -> Encontrado fixedAmount por barcode: {}", presentation.getFixedAmount());
                        return presentation.getFixedAmount();
                    }
                }
            }
        }
        
        // Si no se encontró por barcode, buscar la primera presentación con fixedAmount definido
        for (Presentation presentation : product.getPresentations()) {
            log.info("findFixedAmountForItem -> Revisando presentación: barcode={}, fixedAmount={}",
                presentation.getBarcode(), presentation.getFixedAmount());
            if (presentation.getFixedAmount() != null && presentation.getFixedAmount().compareTo(BigDecimal.ZERO) > 0) {
                log.info("findFixedAmountForItem -> Usando primera presentación con fixedAmount: {}", presentation.getFixedAmount());
                return presentation.getFixedAmount();
            }
        }
        
        log.warn("findFixedAmountForItem -> No se encontró fixedAmount para producto {}", product.getProductCode());
        return null;
    }

    /**
     * Ajusta el stock de productos al actualizar una factura de compra.
     * Calcula las diferencias entre la versión original y la nueva versión,
     * y ajusta el stock en consecuencia.
     * Considera el fixedAmount para productos con tipo de venta diferente a UNIT.
     */
    private void adjustStockForUpdate(
        List<PurchaseInvoiceItem> originalItems, 
        List<PurchaseInvoiceItemDto> newItemsDto
    ) {
        log.info("PurchaseInvoiceServiceImpl -> adjustStockForUpdate");

        // Convertir DTOs a entidades para facilitar el procesamiento
        List<PurchaseInvoiceItem> newItems = newItemsDto.stream()
            .map(itemMapper::mapToEntity)
            .collect(Collectors.toList());

        // Crear mapas para facilitar comparaciones: clave = productId o productCode
        // Los mapas ahora contienen las cantidades reales de stock (considerando fixedAmount)
        Map<String, BigDecimal> originalQuantities = buildStockQuantityMap(originalItems);
        Map<String, BigDecimal> newQuantities = buildStockQuantityMap(newItems);

        // Obtener todas las claves únicas (productos afectados)
        Map<String, BigDecimal> allKeys = new HashMap<>();
        allKeys.putAll(originalQuantities);
        allKeys.putAll(newQuantities);

        // Procesar cada producto afectado
        for (String key : allKeys.keySet()) {
            BigDecimal originalQty = originalQuantities.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal newQty = newQuantities.getOrDefault(key, BigDecimal.ZERO);
            BigDecimal difference = newQty.subtract(originalQty);

            // Si no hay cambio, continuar
            if (difference.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }

            // Buscar el producto
            Product product = findProductByKey(key);
            if (product == null) {
                log.warn("Producto no encontrado para clave: {}", key);
                throw new ResourceNotFoundException("Producto no encontrado: " + key);
            }

            // Ajustar stock según la diferencia (ya está calculada con fixedAmount)
            if (difference.compareTo(BigDecimal.ZERO) > 0) {
                // Incremento: se agregó más cantidad o es un producto nuevo
                product.increaseStock(difference);
                log.info("Stock incrementado para producto {}: +{}", 
                    product.getProductCode(), difference);
            } else {
                // Decremento: se redujo la cantidad o se eliminó el producto
                product.reduceStock(difference.abs());
                log.info("Stock reducido para producto {}: -{}", 
                    product.getProductCode(), difference.abs());
            }

            productRepository.save(product);
        }
    }

    /**
     * Construye un mapa de cantidades de stock reales por producto (key = productId o productCode).
     * Considera el fixedAmount para productos con tipo de venta diferente a UNIT.
     */
    private Map<String, BigDecimal> buildStockQuantityMap(List<PurchaseInvoiceItem> items) {
        Map<String, BigDecimal> map = new HashMap<>();
        
        if (items == null) {
            return map;
        }

        for (PurchaseInvoiceItem item : items) {
            String key = item.getProductId() != null ? 
                item.getProductId() : item.getProductCode();
            
            // Buscar el producto para calcular la cantidad real de stock
            Product product = findProductByKey(key);
            BigDecimal stockQuantity;
            
            if (product != null) {
                stockQuantity = calculateStockQuantity(product, item);
            } else {
                // Si no se encuentra el producto, usar la cantidad directa
                stockQuantity = item.getQuantity();
            }
            
            BigDecimal currentQty = map.getOrDefault(key, BigDecimal.ZERO);
            map.put(key, currentQty.add(stockQuantity));
        }
        
        return map;
    }

    /**
     * Busca un producto por item (primero por productId, luego por productCode)
     */
    private Product findProductByItem(PurchaseInvoiceItem item) {
        if (item.getProductId() != null) {
            return productRepository.findById(Objects.requireNonNull(item.getProductId())).orElse(null);
        } else if (item.getProductCode() != null) {
            // Buscar por productCode usando query
            List<Product> products = productRepository.findAll();
            return products.stream()
                .filter(p -> item.getProductCode().equals(p.getProductCode()))
                .findFirst()
                .orElse(null);
        }
        return null;
    }

    /**
     * Calcula para cada item de la factura:
     * 1. vatAmount = unitCost * quantity * vatRate / 100
     * 2. freightAmount = freightRate (flete por unidad) * quantity, para items con applyFreight=true
     * 3. unitTotalCost = unitCost + (vatAmount / quantity) + (freightAmount / quantity)
     *
     * Si quantity == 0 o null, las divisiones devuelven 0.
     * Si el item no aplica flete o freightRate es 0, freightAmount = 0.
     */
    private void calculateItemCosts(PurchaseInvoice invoice) {
        List<PurchaseInvoiceItem> items = invoice.getItems();
        if (items == null || items.isEmpty()) return;

        BigDecimal freightRate = invoice.getFreightRate() != null ? invoice.getFreightRate() : BigDecimal.ZERO;

        // 1. Calcular vatAmount para cada item
        for (PurchaseInvoiceItem item : items) {
            BigDecimal unitCost = item.getUnitCost() != null ? item.getUnitCost() : BigDecimal.ZERO;
            BigDecimal quantity = item.getQuantity() != null ? item.getQuantity() : BigDecimal.ZERO;
            BigDecimal vatRate = item.getVatRate() != null ? item.getVatRate() : BigDecimal.ZERO;

            BigDecimal vatAmount = unitCost
                .multiply(quantity)
                .multiply(vatRate)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            item.setVatAmount(vatAmount);
        }

        // 2. Flete por item: freightRate es flete por unidad (misma regla que la pantalla de compras)
        for (PurchaseInvoiceItem item : items) {
            BigDecimal quantity = item.getQuantity() != null ? item.getQuantity() : BigDecimal.ZERO;
            if (Boolean.TRUE.equals(item.getApplyFreight()) && freightRate.compareTo(BigDecimal.ZERO) > 0) {
                item.setFreightAmount(freightRate.multiply(quantity).setScale(2, RoundingMode.HALF_UP));
            } else {
                item.setFreightAmount(BigDecimal.ZERO);
            }
        }

        // 3. Calcular unitTotalCost para cada item
        for (PurchaseInvoiceItem item : items) {
            BigDecimal unitCost = item.getUnitCost() != null ? item.getUnitCost() : BigDecimal.ZERO;
            BigDecimal quantity = item.getQuantity() != null ? item.getQuantity() : BigDecimal.ZERO;

            if (quantity.compareTo(BigDecimal.ZERO) == 0) {
                item.setUnitTotalCost(unitCost);
                continue;
            }

            BigDecimal vatPerUnit = item.getVatAmount() != null
                ? item.getVatAmount().divide(quantity, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

            BigDecimal freightPerUnit = item.getFreightAmount() != null
                ? item.getFreightAmount().divide(quantity, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

            item.setUnitTotalCost(unitCost.add(vatPerUnit).add(freightPerUnit));
        }
    }

    @Override
    public PurchaseLastCostInfo getLastCost(String presentationId) {
        log.info("PurchaseInvoiceServiceImpl -> getLastCost: presentationId={}", presentationId);

        Sort sort = Sort.by(Sort.Direction.DESC, "invoiceDate", "createdAt");
        List<PurchaseInvoice> invoices = purchaseInvoiceRepository
                .findByItemPresentationBarcodeWithCost(presentationId, sort);

        for (PurchaseInvoice invoice : invoices) {
            for (PurchaseInvoiceItem item : invoice.getItems()) {
                if (!presentationId.equals(item.getPresentationBarcode())) continue;

                BigDecimal effectiveUnitCost = item.getUnitCost() != null
                        ? item.getUnitCost() : BigDecimal.ZERO;

                // Ignorar ítems sin ningún costo registrado
                if (effectiveUnitCost.compareTo(BigDecimal.ZERO) == 0
                        && (item.getUnitTotalCost() == null || item.getUnitTotalCost().compareTo(BigDecimal.ZERO) == 0)) continue;

                // Calcular componentes por unidad primero, para usarlos en el fallback de unitTotalCost
                BigDecimal vatPerUnit = item.getVatAmount() != null
                        && item.getQuantity() != null
                        && item.getQuantity().compareTo(BigDecimal.ZERO) > 0
                    ? item.getVatAmount().divide(item.getQuantity(), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

                BigDecimal freightPerUnit = item.getFreightAmount() != null
                        && item.getQuantity() != null
                        && item.getQuantity().compareTo(BigDecimal.ZERO) > 0
                    ? item.getFreightAmount().divide(item.getQuantity(), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

                // Facturas guardadas con freightAmount=0 por el reparto anterior por peso:
                // el flete por unidad es el freightRate de la factura
                if (freightPerUnit.compareTo(BigDecimal.ZERO) == 0
                        && Boolean.TRUE.equals(item.getApplyFreight())
                        && invoice.getFreightRate() != null
                        && invoice.getFreightRate().compareTo(BigDecimal.ZERO) > 0) {
                    freightPerUnit = invoice.getFreightRate();
                }

                BigDecimal effectiveUnitTotalCost = effectiveUnitCost.compareTo(BigDecimal.ZERO) > 0
                        ? effectiveUnitCost.add(vatPerUnit).add(freightPerUnit)
                        : item.getUnitTotalCost();

                return PurchaseLastCostInfo.builder()
                        .presentationId(presentationId)
                        .presentationBarcode(item.getPresentationBarcode())
                        .productDescription(item.getDescription())
                        .lastUnitCost(effectiveUnitCost)
                        .lastVatRate(item.getVatRate())
                        .lastVatPerUnit(vatPerUnit)
                        .lastFreightPerUnit(freightPerUnit)
                        .lastUnitTotalCost(effectiveUnitTotalCost)
                        .lastInvoiceId(invoice.getId())
                        .lastInvoiceNumber(invoice.getInvoiceNumber())
                        .lastInvoiceDate(invoice.getInvoiceDate())
                        .lastSupplierId(invoice.getSupplier() != null ? invoice.getSupplier().getId() : null)
                        .lastSupplierName(invoice.getSupplier() != null ? invoice.getSupplier().getName() : null)
                        .build();
            }
        }
        log.info("getLastCost -> No se encontró historial de costo para presentationId={}", presentationId);
        return null;
    }

    @Override
    public List<CostHistoryEntry> getCostHistory(String presentationId, LocalDate fromDate, LocalDate toDate) {
        log.info("PurchaseInvoiceServiceImpl -> getCostHistory: presentationId={}, fromDate={}, toDate={}",
                presentationId, fromDate, toDate);

        Sort sort = Sort.by(Sort.Direction.DESC, "invoiceDate", "createdAt");
        List<PurchaseInvoice> invoices = purchaseInvoiceRepository
                .findByItemPresentationBarcodeWithCost(presentationId, sort);

        List<CostHistoryEntry> result = new ArrayList<>();

        for (PurchaseInvoice invoice : invoices) {
            // Filtro por fecha
            if (fromDate != null && invoice.getInvoiceDate() != null
                    && invoice.getInvoiceDate().isBefore(fromDate)) {
                continue;
            }
            if (toDate != null && invoice.getInvoiceDate() != null
                    && invoice.getInvoiceDate().isAfter(toDate)) {
                continue;
            }

            for (PurchaseInvoiceItem item : invoice.getItems()) {
                if (presentationId.equals(item.getPresentationBarcode())
                        && item.getUnitTotalCost() != null) {
                    result.add(CostHistoryEntry.builder()
                            .invoiceId(invoice.getId())
                            .invoiceNumber(invoice.getInvoiceNumber())
                            .invoiceDate(invoice.getInvoiceDate())
                            .createdAt(invoice.getCreatedAt())
                            .supplierId(invoice.getSupplier() != null ? invoice.getSupplier().getId() : null)
                            .supplierName(invoice.getSupplier() != null ? invoice.getSupplier().getName() : null)
                            .presentationId(presentationId)
                            .presentationBarcode(item.getPresentationBarcode())
                            .productDescription(item.getDescription())
                            .quantity(item.getQuantity())
                            .unitCost(item.getUnitCost())
                            .vatRate(item.getVatRate())
                            .vatAmount(item.getVatAmount())
                            .freightAmount(item.getFreightAmount())
                            .unitTotalCost(item.getUnitTotalCost())
                            .build());
                }
            }
        }
        log.info("getCostHistory -> {} entradas encontradas para presentationId={}", result.size(), presentationId);
        return result;
    }

    /**
     * Busca un producto por clave (puede ser productId o productCode)
     */
    private Product findProductByKey(String key) {
        // Intentar buscar por ID primero
        Optional<Product> productById = productRepository.findById(key);
        if (productById.isPresent()) {
            return productById.get();
        }

        // Si no se encuentra por ID, buscar por productCode
        List<Product> products = productRepository.findAll();
        return products.stream()
            .filter(p -> key.equals(p.getProductCode()))
            .findFirst()
            .orElse(null);
    }

    private static LocalDate toLocalDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate ld) return ld;
        if (value instanceof java.util.Date d) return d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
        if (value instanceof String s && !s.isBlank()) {
            try { return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s); } catch (Exception ignored) { }
        }
        return null;
    }

    /** Costo por unidad de un ítem: {costo, IVA/u, flete/u, total/u}. Misma regla que getLastCost. */
    private BigDecimal[] unitCostBreakdown(PurchaseInvoice invoice, PurchaseInvoiceItem item) {
        BigDecimal unitCost = item.getUnitCost() != null ? item.getUnitCost() : BigDecimal.ZERO;
        BigDecimal qty = item.getQuantity();
        boolean hasQty = qty != null && qty.compareTo(BigDecimal.ZERO) > 0;
        BigDecimal vatPerUnit = item.getVatAmount() != null && hasQty
                ? item.getVatAmount().divide(qty, 2, RoundingMode.HALF_UP)
                : unitCost.multiply(item.getVatRate() != null ? item.getVatRate() : BigDecimal.ZERO)
                          .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        BigDecimal freightPerUnit = item.getFreightAmount() != null && hasQty
                ? item.getFreightAmount().divide(qty, 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        if (freightPerUnit.compareTo(BigDecimal.ZERO) == 0
                && Boolean.TRUE.equals(item.getApplyFreight())
                && invoice.getFreightRate() != null
                && invoice.getFreightRate().compareTo(BigDecimal.ZERO) > 0) {
            freightPerUnit = invoice.getFreightRate();
        }
        BigDecimal total = unitCost.compareTo(BigDecimal.ZERO) > 0
                ? unitCost.add(vatPerUnit).add(freightPerUnit)
                : (item.getUnitTotalCost() != null ? item.getUnitTotalCost() : BigDecimal.ZERO);
        return new BigDecimal[]{unitCost, vatPerUnit, freightPerUnit, total};
    }

    /** true si la factura "other" se registró antes que "current" (fecha de factura y, si empatan, fecha de creación) */
    private static boolean isBefore(PurchaseInvoice other, PurchaseInvoice current) {
        LocalDate od = other.getInvoiceDate(), cd = current.getInvoiceDate();
        if (od != null && cd != null && !od.isEqual(cd)) return od.isBefore(cd);
        OffsetDateTime oc = other.getCreatedAt(), cc = current.getCreatedAt();
        if (oc != null && cc != null) return oc.isBefore(cc);
        return od != null && cd != null && od.isBefore(cd);
    }

    // ── Corrección de factura (datos que no afectan inventario) ─────────────

    @Override
    public PurchaseInvoiceDto correctInvoice(String id, com.co.jarvis.dto.PurchaseInvoiceCorrectionRequest req,
                                             String userId, String userName) {
        log.info("PurchaseInvoiceServiceImpl -> correctInvoice: {}", id);
        PurchaseInvoice invoice = purchaseInvoiceRepository.findById(id)
            .orElseThrow(() -> new ResourceNotFoundException("Factura no encontrada"));

        if (invoice.getStatus() == EPurchaseInvoiceStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No se puede corregir una factura anulada");
        }
        if (req == null || req.getReason() == null || req.getReason().trim().length() < 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debe indicar el motivo de la corrección (mínimo 5 caracteres)");
        }

        List<com.co.jarvis.entity.PurchaseInvoiceCorrection.Change> changes = new ArrayList<>();
        List<PurchaseInvoiceItem> items = invoice.getItems() != null ? invoice.getItems() : new ArrayList<>();

        // ── 1. Validar todo antes de modificar (no hay transacciones) ──
        String newNumber = req.getInvoiceNumber() != null ? req.getInvoiceNumber().trim() : null;
        if (newNumber != null && newNumber.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El número de factura no puede quedar vacío");
        }
        if (req.getFreightRate() != null && req.getFreightRate().compareTo(BigDecimal.ZERO) < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El flete por unidad no puede ser negativo");
        }

        Supplier newSupplier = null;
        String currentSupplierId = invoice.getSupplier() != null ? invoice.getSupplier().getId() : null;
        if (req.getSupplierId() != null && !req.getSupplierId().equals(currentSupplierId)) {
            boolean hasPayments = (invoice.getLinkedPayments() != null && !invoice.getLinkedPayments().isEmpty())
                || (invoice.getLegacyPaidAmount() != null && invoice.getLegacyPaidAmount().compareTo(BigDecimal.ZERO) > 0);
            if (hasPayments) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No se puede cambiar el proveedor: la factura tiene pagos vinculados. Desvincule los pagos primero.");
            }
            newSupplier = mongoTemplate.findById(req.getSupplierId(), Supplier.class);
            if (newSupplier == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Proveedor no encontrado");
            }
        }

        if (req.getItems() != null) {
            for (var ic : req.getItems()) {
                if (ic.getIndex() == null || ic.getIndex() < 0 || ic.getIndex() >= items.size()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ítem inválido en la corrección");
                }
                PurchaseInvoiceItem it = items.get(ic.getIndex());
                if (ic.getPresentationBarcode() != null && !ic.getPresentationBarcode().equals(it.getPresentationBarcode())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "La factura cambió mientras se editaba. Recargue e intente de nuevo.");
                }
                if (ic.getUnitCost() != null && ic.getUnitCost().compareTo(BigDecimal.ZERO) < 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El costo unitario no puede ser negativo: " + it.getDescription());
                }
                if (ic.getVatRate() != null && (ic.getVatRate().compareTo(BigDecimal.ZERO) < 0
                        || ic.getVatRate().compareTo(BigDecimal.valueOf(100)) > 0)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El % IVA debe estar entre 0 y 100: " + it.getDescription());
                }
            }
        }

        // ── 2. Aplicar cambios del encabezado ──
        if (newNumber != null && !newNumber.equals(invoice.getInvoiceNumber())) {
            changes.add(change("invoiceNumber", null, null, invoice.getInvoiceNumber(), newNumber));
            invoice.setInvoiceNumber(newNumber);
        }
        if (req.getInvoiceDate() != null && !req.getInvoiceDate().equals(invoice.getInvoiceDate())) {
            changes.add(change("invoiceDate", null, null, String.valueOf(invoice.getInvoiceDate()), req.getInvoiceDate().toString()));
            invoice.setInvoiceDate(req.getInvoiceDate());
        }
        if (newSupplier != null) {
            String oldName = invoice.getSupplier() != null ? invoice.getSupplier().getName() : null;
            changes.add(change("supplier", null, null, oldName, newSupplier.getName()));
            invoice.setSupplier(SupplierRef.builder().id(newSupplier.getId()).name(newSupplier.getName()).build());
        }
        if (req.getPaymentType() != null && req.getPaymentType() != invoice.getPaymentType()) {
            changes.add(change("paymentType", null, null, String.valueOf(invoice.getPaymentType()), req.getPaymentType().name()));
            invoice.setPaymentType(req.getPaymentType());
        }
        if (req.getFreightRate() != null && !sameAmount(req.getFreightRate(), invoice.getFreightRate())) {
            changes.add(change("freightRate", null, null, plain(invoice.getFreightRate()), plain(req.getFreightRate())));
            invoice.setFreightRate(req.getFreightRate());
        }

        // ── 3. Aplicar cambios por ítem ──
        List<PurchaseInvoiceItem> unitCostChanged = new ArrayList<>();
        if (req.getItems() != null) {
            for (var ic : req.getItems()) {
                PurchaseInvoiceItem it = items.get(ic.getIndex());
                if (ic.getUnitCost() != null && !sameAmount(ic.getUnitCost(), it.getUnitCost())) {
                    changes.add(change("unitCost", ic.getIndex(), it.getDescription(), plain(it.getUnitCost()), plain(ic.getUnitCost())));
                    it.setUnitCost(ic.getUnitCost());
                    unitCostChanged.add(it);
                }
                if (ic.getVatRate() != null && !sameAmount(ic.getVatRate(), it.getVatRate())) {
                    changes.add(change("vatRate", ic.getIndex(), it.getDescription(), plain(it.getVatRate()), plain(ic.getVatRate())));
                    it.setVatRate(ic.getVatRate());
                }
                if (ic.getApplyFreight() != null && !ic.getApplyFreight().equals(Boolean.TRUE.equals(it.getApplyFreight()))) {
                    changes.add(change("applyFreight", ic.getIndex(), it.getDescription(),
                        String.valueOf(Boolean.TRUE.equals(it.getApplyFreight())), String.valueOf(ic.getApplyFreight())));
                    it.setApplyFreight(ic.getApplyFreight());
                }
            }
        }

        if (changes.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay cambios para guardar");
        }

        // ── 4. Recalcular costos, totales y estado de pago ──
        BigDecimal previousTotal = invoice.getTotalAmount();
        String previousStatus = invoice.getPaymentStatus();
        for (PurchaseInvoiceItem it : items) {
            if (it.getUnitCost() != null && it.getQuantity() != null) {
                it.setTotalCost(it.getUnitCost().multiply(it.getQuantity()).setScale(2, RoundingMode.HALF_UP));
            }
        }
        calculateItemCosts(invoice);
        recalculateInvoiceTotals(invoice);
        purchasePaymentService.refreshPaymentStatus(invoice);
        invoice.setUpdatedAt(OffsetDateTime.now());

        if (invoice.getCorrections() == null) invoice.setCorrections(new ArrayList<>());
        invoice.getCorrections().add(com.co.jarvis.entity.PurchaseInvoiceCorrection.builder()
            .timestamp(OffsetDateTime.now())
            .userId(userId)
            .userName(userName)
            .reason(req.getReason().trim())
            .previousTotal(previousTotal)
            .newTotal(invoice.getTotalAmount())
            .previousPaymentStatus(previousStatus)
            .newPaymentStatus(invoice.getPaymentStatus())
            .changes(changes)
            .build());

        invoice = purchaseInvoiceRepository.save(invoice);

        // ── 5. Costo de la presentación en el producto: solo si esta factura es su compra más reciente ──
        for (PurchaseInvoiceItem it : unitCostChanged) {
            try {
                if (isLatestPurchaseOf(invoice, it.getPresentationBarcode())) {
                    Product product = findProductByItem(it);
                    if (product != null && product.updatePresentationCost(it.getPresentationBarcode(), it.getUnitCost())) {
                        productRepository.save(product);
                    }
                }
            } catch (Exception e) {
                log.warn("correctInvoice -> no se pudo actualizar costo de presentación {}: {}", it.getPresentationBarcode(), e.getMessage());
            }
        }

        log.info("PurchaseInvoiceServiceImpl -> correctInvoice -> {} cambios en factura {} por {}", changes.size(), id, userName);
        return mapper.mapToDto(invoice);
    }

    /** true si la compra más reciente (no anulada) de la presentación es esta factura */
    private boolean isLatestPurchaseOf(PurchaseInvoice invoice, String barcode) {
        if (barcode == null) return false;
        Sort sort = Sort.by(Sort.Direction.DESC, "invoiceDate", "createdAt");
        for (PurchaseInvoice other : purchaseInvoiceRepository.findByItemPresentationBarcodeWithCost(barcode, sort)) {
            if (other.getStatus() == EPurchaseInvoiceStatus.CANCELLED) continue;
            return invoice.getId().equals(other.getId());
        }
        return false;
    }

    private static com.co.jarvis.entity.PurchaseInvoiceCorrection.Change change(
            String field, Integer idx, String desc, String oldV, String newV) {
        return com.co.jarvis.entity.PurchaseInvoiceCorrection.Change.builder()
            .field(field).itemIndex(idx).itemDescription(desc).oldValue(oldV).newValue(newV).build();
    }

    private static boolean sameAmount(BigDecimal a, BigDecimal b) {
        BigDecimal x = a != null ? a : BigDecimal.ZERO;
        BigDecimal y = b != null ? b : BigDecimal.ZERO;
        return x.compareTo(y) == 0;
    }

    private static String plain(BigDecimal v) {
        return v != null ? v.stripTrailingZeros().toPlainString() : "0";
    }

    @Override
    public List<com.co.jarvis.dto.PreviousCostItem> getPreviousCosts(String invoiceId) {
        log.info("PurchaseInvoiceServiceImpl -> getPreviousCosts: invoiceId={}", invoiceId);
        PurchaseInvoice current = purchaseInvoiceRepository.findById(invoiceId)
                .orElseThrow(() -> new ResourceNotFoundException(MessageConstants.RESOURCE_NOT_FOUND));
        List<PurchaseInvoiceItem> items = current.getItems() != null ? current.getItems() : List.of();
        List<String> barcodes = items.stream()
                .map(PurchaseInvoiceItem::getPresentationBarcode)
                .filter(Objects::nonNull).distinct().toList();
        if (barcodes.isEmpty()) return List.of();

        Query query = new Query(Criteria.where("items.presentationBarcode").in(barcodes).and("id").ne(invoiceId))
                .with(Sort.by(Sort.Direction.DESC, "invoiceDate", "createdAt"));
        List<PurchaseInvoice> others = mongoTemplate.find(query, PurchaseInvoice.class);

        // Compra anterior por barcode: la más reciente de las registradas antes de esta factura
        Map<String, Object[]> previousByBarcode = new HashMap<>();
        for (PurchaseInvoice other : others) {
            if (other.getStatus() == EPurchaseInvoiceStatus.CANCELLED || !isBefore(other, current)) continue;
            if (other.getItems() == null) continue;
            for (PurchaseInvoiceItem it : other.getItems()) {
                String bc = it.getPresentationBarcode();
                if (bc == null || previousByBarcode.containsKey(bc) || !barcodes.contains(bc)) continue;
                BigDecimal[] cost = unitCostBreakdown(other, it);
                if (cost[3].compareTo(BigDecimal.ZERO) <= 0) continue; // sin costo registrado
                previousByBarcode.put(bc, new Object[]{other, it, cost});
            }
        }

        List<com.co.jarvis.dto.PreviousCostItem> result = new ArrayList<>();
        java.util.Set<String> done = new java.util.HashSet<>();
        for (PurchaseInvoiceItem item : items) {
            String bc = item.getPresentationBarcode();
            if (bc == null || !done.add(bc)) continue;
            double currentTotal = unitCostBreakdown(current, item)[3].doubleValue();
            Object[] prev = previousByBarcode.get(bc);
            if (prev == null) {
                result.add(new com.co.jarvis.dto.PreviousCostItem(bc, currentTotal,
                        null, null, null, null, null, null, null, null, null, null));
                continue;
            }
            PurchaseInvoice pInv = (PurchaseInvoice) prev[0];
            PurchaseInvoiceItem pItem = (PurchaseInvoiceItem) prev[1];
            BigDecimal[] c = (BigDecimal[]) prev[2];
            result.add(new com.co.jarvis.dto.PreviousCostItem(
                    bc, currentTotal,
                    c[0].doubleValue(), c[1].doubleValue(), c[2].doubleValue(), c[3].doubleValue(),
                    pItem.getQuantity() != null ? pItem.getQuantity().doubleValue() : null,
                    pInv.getId(), pInv.getInvoiceNumber(),
                    pInv.getInvoiceDate() != null ? pInv.getInvoiceDate().toString() : null,
                    pInv.getSupplier() != null ? pInv.getSupplier().getId() : null,
                    pInv.getSupplier() != null ? pInv.getSupplier().getName() : null));
        }
        return result;
    }

    @Override
    public List<BulkLastCostItem> bulkGetLastCost(List<String> barcodes) {
        log.info("PurchaseInvoiceServiceImpl -> bulkGetLastCost: {} barcodes", barcodes.size());

        if (barcodes == null || barcodes.isEmpty()) {
            return List.of();
        }

        // Paso 1: Agregación para obtener último costo de facturas de compra
        List<AggregationOperation> operations = new ArrayList<>();

        // $match: filtrar facturas con items que tengan alguno de los barcodes
        operations.add(Aggregation.match(
            Criteria.where("items.presentationBarcode").in(barcodes)
        ));

        // $unwind: desanidar items
        operations.add(Aggregation.unwind("items"));

        // $match: filtrar solo items con barcodes en la lista
        operations.add(Aggregation.match(
            Criteria.where("items.presentationBarcode").in(barcodes)
        ));

        // $sort: ordenar por fecha de factura descendente
        // Nombres reales de los campos en Mongo (@Field): la agregación sin tipo no los traduce
        operations.add(Aggregation.sort(
            Sort.by(Sort.Direction.DESC, "invoice_date", "created_at")
        ));

        // $group: agrupar por barcode, tomar el primero (más reciente)
        operations.add(Aggregation.group("items.presentationBarcode")
            .first("items.presentationBarcode").as("barcode")
            .first("items.description").as("productDescription")
            .first("items.unitCost").as("unitCost")
            .first("items.vatRate").as("vatRate")
            .first("items.vatAmount").as("vatAmount")
            .first("items.quantity").as("quantity")
            .first("items.freightAmount").as("freightAmount")
            .first("items.unitTotalCost").as("unitTotalCost")
            .first("_id").as("invoiceId")
            .first("invoice_number").as("invoiceNumber")
            .first("invoice_date").as("invoiceDate")
            .first("supplier.id").as("supplierId")
            .first("supplier.name").as("supplierName")
        );

        Aggregation aggregation = Aggregation.newAggregation(operations);
        AggregationResults<Map> results = mongoTemplate.aggregate(
            aggregation, "PURCHASE_INVOICES", Map.class
        );

        // Mapear resultados a BulkLastCostItem con source PURCHASE_INVOICE
        Map<String, BulkLastCostItem> resultMap = new HashMap<>();
        for (Map doc : results.getMappedResults()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = doc;
            String barcode = (String) map.get("barcode");
           
            if (barcode != null) {
                BigDecimal unitCost = getDecimal(map.get("unitCost"));
                BigDecimal vatRate = getDecimal(map.get("vatRate"));
                BigDecimal vatAmount = getDecimal(map.get("vatAmount"));
                BigDecimal quantity = getDecimal(map.get("quantity"));
                BigDecimal freightAmount = getDecimal(map.get("freightAmount"));
                BigDecimal unitTotalCost = getDecimal(map.get("unitTotalCost"));

                BigDecimal vatPerUnit = (vatAmount != null && quantity != null && quantity.compareTo(BigDecimal.ZERO) > 0)
                    ? vatAmount.divide(quantity, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
                BigDecimal freightPerUnit = (freightAmount != null && quantity != null && quantity.compareTo(BigDecimal.ZERO) > 0)
                    ? freightAmount.divide(quantity, 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

                // Fallback: si unitTotalCost no fue guardado, recalcular desde componentes
                if (unitTotalCost == null || unitTotalCost.compareTo(BigDecimal.ZERO) == 0) {
                    BigDecimal base = unitCost != null ? unitCost : BigDecimal.ZERO;
                    unitTotalCost = base.add(vatPerUnit).add(freightPerUnit);
                }

                LocalDate invoiceDate = toLocalDate(map.get("invoiceDate"));
                String invoiceDateStr = invoiceDate != null ? invoiceDate.toString() : null;

                resultMap.put(barcode, new BulkLastCostItem(
                    barcode,
                    barcode,
                    (String) map.get("productDescription"),
                    unitCost != null ? unitCost.doubleValue() : 0,
                    vatRate != null ? vatRate.doubleValue() : 0,
                    vatPerUnit.doubleValue(),
                    freightPerUnit.doubleValue(),
                    unitTotalCost != null ? unitTotalCost.doubleValue() : 0,
                    map.get("invoiceId") != null ? map.get("invoiceId").toString() : null,
                    (String) map.get("invoiceNumber"),
                    invoiceDateStr,
                    (String) map.get("supplierId"),
                    (String) map.get("supplierName"),
                    CostSource.PURCHASE_INVOICE
                ));
            }
        }

        // Paso 2: Fallback a Product.costPrice para barcodes sin historial
        List<String> barcodesWithoutHistory = barcodes.stream()
            .filter(b -> !resultMap.containsKey(b))
            .toList();

        if (!barcodesWithoutHistory.isEmpty()) {
            // Usar MongoTemplate para buscar productos con presentaciones en la lista
            Query query = new Query(Criteria.where("presentations.barcode").in(barcodesWithoutHistory));
            List<Product> products = mongoTemplate.find(query, Product.class);
            for (Product product : products) {
                if (product.getPresentations() != null) {
                    for (Presentation pres : product.getPresentations()) {
                        String barcode = pres.getBarcode();
                        if (barcode != null && barcodesWithoutHistory.contains(barcode) && !resultMap.containsKey(barcode)) {
                            BigDecimal costPrice = pres.getCostPrice() != null ? pres.getCostPrice() : BigDecimal.ZERO;
                            resultMap.put(barcode, new BulkLastCostItem(
                                barcode,
                                barcode,
                                product.getDescription(),
                                costPrice.doubleValue(),
                                0,
                                0,
                                0,
                                costPrice.doubleValue(),
                                null,
                                null,
                                null,
                                null,
                                null,
                                CostSource.PRODUCT_ENTITY
                            ));
                        }
                    }
                }
            }
        }

        // Retornar lista manteniendo orden de entrada (solo barcodes encontrados)
        List<BulkLastCostItem> finalResult = barcodes.stream()
            .filter(resultMap::containsKey)
            .map(resultMap::get)
            .toList();

        log.info("bulkGetLastCost -> {} resultados encontrados", finalResult.size());
        return finalResult;
    }

    private BigDecimal getDecimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal) return (BigDecimal) value;
        // MongoDB devuelve Decimal128 para campos BigDecimal en agregaciones
        if (value instanceof Decimal128) return ((Decimal128) value).bigDecimalValue();
        if (value instanceof Double) return BigDecimal.valueOf((Double) value);
        if (value instanceof Integer) return BigDecimal.valueOf((Integer) value);
        if (value instanceof Long) return BigDecimal.valueOf((Long) value);
        // Números almacenados como String en MongoDB
        if (value instanceof String) {
            try { return new BigDecimal((String) value); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }
}
