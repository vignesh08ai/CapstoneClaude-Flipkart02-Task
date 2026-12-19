package com.storefront.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import com.storefront.inventory.InventoryService.Request;
import com.storefront.testsupport.StandardCatalogueTest;

/** T21: stock changes (FR-3.3, NFR-2). Standard catalogue stock: P1-M 10, P1-L 3, P2-32 5, P6-PB 15. */
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class InventoryServiceIT extends StandardCatalogueTest {

	@Autowired
	InventoryService inventory;
	@Autowired
	TransactionTemplate tx;

	private long id(String sku) {
		return jdbc.sql("SELECT id FROM variant WHERE sku = :s").param("s", sku).query(Long.class).single();
	}

	private int stock(String sku) {
		return inventory.available(id(sku));
	}

	@Test
	void deductTakesTheStockAndBumpsTheVersion() {
		tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-M"), 4), new Request(id("P6-PB"), 15))));
		assertThat(stock("P1-M")).isEqualTo(6);
		assertThat(stock("P6-PB")).isZero();
		assertThat(jdbc.sql("SELECT version FROM inventory WHERE variant_id = :v").param("v", id("P1-M")).query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void deductIsAllOrNothingAndNamesEveryShortVariant() {
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(
				new Request(id("P1-M"), 2), new Request(id("P1-L"), 4), new Request(id("P2-32"), 6)))))
			.isInstanceOfSatisfying(InsufficientStockException.class, e -> assertThat(e.shortages()).containsExactly(
					new Shortage(id("P1-L"), 4, 3), new Shortage(id("P2-32"), 6, 5)));
		assertThat(stock("P1-M")).as("the variant that was fine is rolled back too").isEqualTo(10);
		assertThat(stock("P1-L")).isEqualTo(3);
	}

	@Test
	void takingExactlyTheStockWorksAndOneMoreDoesNot() {
		tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-L"), 3))));
		assertThat(stock("P1-L")).isZero();
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-L"), 1)))))
			.isInstanceOfSatisfying(InsufficientStockException.class, e -> assertThat(e.shortages()).containsExactly(new Shortage(id("P1-L"), 1, 0)));
	}

	@Test
	void aVariantWithoutAStockRowCountsAsSoldOut() {
		jdbc.sql("DELETE FROM inventory WHERE variant_id = :v").param("v", id("P1-L")).update();
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-L"), 1)))))
			.isInstanceOf(InsufficientStockException.class);
		assertThat(inventory.available(id("P1-L"))).isZero();
	}

	@Test
	void requestsForTheSameVariantAreAddedTogether() {
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-L"), 2), new Request(id("P1-L"), 2)))))
			.isInstanceOf(InsufficientStockException.class);
		assertThat(InventoryService.merged(List.of(new Request(9, 1), new Request(3, 2), new Request(9, 4))))
			.containsExactly(new Request(3, 2), new Request(9, 5));
	}

	@Test
	void aQuantityBelowOneIsRejectedSoNobodyCanAddStockThroughDeduct() {
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-M"), -5)))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-M"), 0)))))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(stock("P1-M")).isEqualTo(10);
	}

	@Test
	void deductAndRestoreMustRunInsideATransaction() {
		assertThatThrownBy(() -> inventory.deduct(List.of(new Request(id("P1-M"), 1)))).isInstanceOf(IllegalTransactionStateException.class);
		assertThatThrownBy(() -> inventory.restore(List.of(new Request(id("P1-M"), 1)))).isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void restoreGivesStockBack() {
		tx.executeWithoutResult(s -> inventory.deduct(List.of(new Request(id("P1-M"), 7))));
		tx.executeWithoutResult(s -> inventory.restore(List.of(new Request(id("P1-M"), 5))));
		assertThat(stock("P1-M")).isEqualTo(8);
	}

	@Test
	void theDatabaseItselfRefusesNegativeStockAsALastLineOfDefence() {
		assertThatThrownBy(() -> jdbc.sql("UPDATE inventory SET available = -1 WHERE variant_id = :v").param("v", id("P1-M")).update())
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void transactionsTakingTheSameVariantsInOppositeCallOrderNeverDeadlock() throws Exception {
		long a = id("P6-PB");
		long b = id("P1-M");
		jdbc.sql("UPDATE inventory SET available = 1000").update();
		int threads = 8;
		int rounds = 40;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch go = new CountDownLatch(1);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < threads; t++) {
				boolean reversed = t % 2 == 1;
				futures.add(pool.submit(() -> {
					go.await();
					for (int i = 0; i < rounds; i++) {
						List<Request> list = reversed ? List.of(new Request(b, 1), new Request(a, 1)) : List.of(new Request(a, 1), new Request(b, 1));
						tx.executeWithoutResult(s -> inventory.deduct(list));
					}
					return null;
				}));
			}
			go.countDown();
			for (Future<?> f : futures) {
				f.get(60, TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(inventory.available(a)).isEqualTo(1000 - threads * rounds);
		assertThat(inventory.available(b)).isEqualTo(1000 - threads * rounds);
	}
}
