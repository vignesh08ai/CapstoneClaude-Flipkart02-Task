package com.storefront.inventory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock changes (T21; FR-3.3, NFR-2). Overselling is prevented in the database, not in Java:
 *
 * <ul>
 * <li>each deduction is one conditional statement, {@code UPDATE ... SET available = available - n WHERE
 * variant_id = ? AND available >= n}. Concurrent buyers of the last unit queue on the row lock and the second
 * one's condition is false when it gets its turn, so exactly one succeeds;</li>
 * <li>variants are always processed in ascending id order, so two orders that share variants take their locks in the
 * same order and cannot deadlock (design review, section 6.2);</li>
 * <li>{@code CHECK (available >= 0)} on the table is the last line of defence.</li>
 * </ul>
 *
 * {@link #deduct} must run inside the caller's transaction (it refuses to run without one): the deductions are
 * kept only if the whole order commits, and rolled back with it otherwise.
 */
@Service
public class InventoryService {

	/** A quantity wanted of one variant. */
	public record Request(long variantId, int quantity) {
	}

	private final JdbcClient jdbc;

	InventoryService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Takes the stock, all or nothing. If any variant is short, throws {@link InsufficientStockException}
	 * naming every short variant with its current stock; the caller's transaction then rolls back. Requests for the
	 * same variant are added together.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void deduct(List<Request> requests) {
		List<Request> ordered = merged(requests);
		List<Shortage> shortages = new ArrayList<>();
		for (Request r : ordered) {
			int updated = jdbc.sql("""
					UPDATE inventory SET available = available - :qty, version = version + 1
					WHERE variant_id = :vid AND available >= :qty
					""")
				.param("qty", r.quantity())
				.param("vid", r.variantId())
				.update();
			if (updated == 0) {
				shortages.add(new Shortage(r.variantId(), r.quantity(), available(r.variantId())));
			}
		}
		if (!shortages.isEmpty()) {
			throw new InsufficientStockException(shortages);
		}
	}

	/** Gives stock back (cancellation, T31). Runs in the caller's transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void restore(List<Request> requests) {
		for (Request r : merged(requests)) {
			jdbc.sql("UPDATE inventory SET available = available + :qty, version = version + 1 WHERE variant_id = :vid")
				.param("qty", r.quantity())
				.param("vid", r.variantId())
				.update();
		}
	}

	/** Units on the shelf now (0 for a variant with no stock row). */
	@Transactional(readOnly = true)
	public int available(long variantId) {
		return jdbc.sql("SELECT available FROM inventory WHERE variant_id = :vid")
			.param("vid", variantId)
			.query(Integer.class)
			.optional()
			.orElse(0);
	}

	/** One request per variant (quantities added), in ascending variant id order. */
	static List<Request> merged(List<Request> requests) {
		if (requests.stream().anyMatch(r -> r.quantity() < 1)) {
			throw new IllegalArgumentException("quantity must be at least 1");
		}
		return requests.stream()
			.collect(java.util.stream.Collectors.toMap(Request::variantId, Request::quantity, Math::addExact))
			.entrySet()
			.stream()
			.map(e -> new Request(e.getKey(), e.getValue()))
			.sorted(Comparator.comparingLong(Request::variantId))
			.toList();
	}
}
