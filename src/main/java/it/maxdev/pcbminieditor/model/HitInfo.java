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
package it.maxdev.pcbminieditor.model;

public class HitInfo {
    public ObjectType type = ObjectType.NONE;
    public int index = -1;

    public HitInfo() {}

    public HitInfo(ObjectType type, int index) {
        this.type = type;
        this.index = index;
    }

    public boolean isValid() {
        return type != ObjectType.NONE && index >= 0;
    }
}