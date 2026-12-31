/*
 * Copyright 2027 Massimiliano Licchiello
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package it.maxdev.pcbminieditor.cnc;

import java.io.IOException;

/** Canale a byte verso il controller: porta seriale reale oppure simulatore. */
public interface SerialLink extends AutoCloseable {
    void open() throws IOException;
    /** Blocca al massimo qualche decimo di secondo; 0 se non è arrivato nulla. Eccezione se il canale è caduto. */
    int read(byte[] buffer) throws IOException;
    void write(byte[] data) throws IOException;
    @Override void close();
}
